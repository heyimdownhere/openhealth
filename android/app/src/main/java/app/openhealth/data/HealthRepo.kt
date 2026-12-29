// Reads steps, distance, calories, workouts, watch and body data from Health Connect
// (written by Samsung Health, OpenPad and others). OpenHealth writes what you type in
// (height, weight, water, food) and, only if you turn it on, the phone's own steps.
package app.openhealth.data

import android.content.Context
import android.os.Build
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Volume
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.Period
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicReference
import kotlin.reflect.KClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext

/** Like [runCatching], but a cancelled coroutine still stops. */
inline fun <T> attempt(block: () -> T): Result<T> = runCatching(block).onFailure { if (it is CancellationException) throw it }

fun canRead(type: KClass<out Record>): String = HealthPermission.getReadPermission(type)
fun canWrite(type: KClass<out Record>): String = HealthPermission.getWritePermission(type)

private val Record.pkg: String get() = metadata.dataOrigin.packageName

private fun LocalDate.startIn(zone: ZoneId): Instant = atStartOfDay(zone).toInstant()

/** Measured for a day and for a single workout. */
private val ACTIVITY = setOf(StepsRecord.COUNT_TOTAL, DistanceRecord.DISTANCE_TOTAL, ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL,
    TotalCaloriesBurnedRecord.ENERGY_TOTAL)

private fun activity(r: AggregationResult) = WorkoutStats(
    steps = r[StepsRecord.COUNT_TOTAL],
    meters = r[DistanceRecord.DISTANCE_TOTAL]?.inMeters,
    activeKcal = r[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.inKilocalories,
    totalKcal = r[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.inKilocalories,
)

class HealthRepo(private val ctx: Context) {
    private val client by lazy { HealthConnectClient.getOrCreate(ctx) }

    val available: Boolean
        get() = HealthConnectClient.getSdkStatus(ctx) == HealthConnectClient.SDK_AVAILABLE

    companion object {
        /** Needed for the app to work at all; everything else is optional. */
        val CORE = setOf(canRead(StepsRecord::class), canRead(DistanceRecord::class), canRead(ActiveCaloriesBurnedRecord::class),
            canRead(TotalCaloriesBurnedRecord::class), canRead(ExerciseSessionRecord::class))
        val WATCH = setOf(canRead(HeartRateRecord::class), canRead(RestingHeartRateRecord::class), canRead(SleepSessionRecord::class),
            canRead(OxygenSaturationRecord::class))
        val HRV = setOf(canRead(HeartRateVariabilityRmssdRecord::class))
        /** Samsung Health writes the watch's body composition readings here. */
        val BODY = setOf(canRead(WeightRecord::class), canRead(BodyFatRecord::class))
        val PROFILE = setOf(canRead(HeightRecord::class), canWrite(HeightRecord::class), canWrite(WeightRecord::class))
        val WATER_WRITE = setOf(canRead(HydrationRecord::class), canWrite(HydrationRecord::class))
        val FOOD_WRITE = setOf(canRead(NutritionRecord::class), canWrite(NutritionRecord::class))
        /** The water and food log. */
        val LOG = WATER_WRITE + FOOD_WRITE
        /** The phone's own steps: asked for only when that's turned on. */
        val STEPS_WRITE = setOf(canWrite(StepsRecord::class))

        /** Every type the data check lists, in the order shown. */
        val TYPES: Map<String, KClass<out Record>> = linkedMapOf(
            "Steps" to StepsRecord::class,
            "Distance" to DistanceRecord::class,
            "Active calories" to ActiveCaloriesBurnedRecord::class,
            "Total calories" to TotalCaloriesBurnedRecord::class,
            "Workouts" to ExerciseSessionRecord::class,
            "Heart rate" to HeartRateRecord::class,
            "Resting heart rate" to RestingHeartRateRecord::class,
            "Sleep" to SleepSessionRecord::class,
            "Blood oxygen" to OxygenSaturationRecord::class,
            "Heart rate variability" to HeartRateVariabilityRmssdRecord::class,
            "Weight" to WeightRecord::class,
            "Body fat" to BodyFatRecord::class,
            "Height" to HeightRecord::class,
            "Water" to HydrationRecord::class,
            "Food" to NutritionRecord::class,
        )
    }

    private fun feature(f: Int) = runCatching {
        client.features.getFeatureStatus(f) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
    }.getOrDefault(false)

    /**
     * Everything to ask for at once. Where this phone's Health Connect has them, that includes
     * reading older than 30 days (to page back) and in the background (to keep the widget current).
     */
    fun permissions(): Set<String> = buildSet {
        addAll(CORE + WATCH + HRV + BODY + PROFILE + LOG)
        if (feature(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY)) add(HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY)
        if (feature(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND)) add(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND)
    }

    /** How long the last vitals read took, and what went wrong in it (for the troubleshooting log). */
    @Volatile var lastVitalsMs = 0L
    @Volatile var lastVitalsError: String? = null

    /**
     * Health Connect calls and turning records into the app's data run off the main thread
     * (an HRV read alone can be tens of thousands of records); callers get the result back on theirs.
     */
    private suspend fun <T> bg(block: suspend CoroutineScope.() -> T): T = withContext(Dispatchers.Default, block)

    suspend fun granted(): Set<String> = bg { client.permissionController.getGrantedPermissions() }

    /** From the start of [date] to its end, or to now when it isn't over. */
    private fun range(date: LocalDate, zone: ZoneId): TimeRangeFilter {
        val start = date.startIn(zone)
        return TimeRangeFilter.between(start, maxOf(start, minOf(date.plusDays(1).startIn(zone), Instant.now())))
    }

    private fun lastDays(days: Long): TimeRangeFilter = Instant.now().let { TimeRangeFilter.between(it.minus(Duration.ofDays(days)), it) }

    private suspend fun totals(metrics: Set<AggregateMetric<*>>, range: TimeRangeFilter, from: Set<DataOrigin> = emptySet()) =
        client.aggregate(AggregateRequest(metrics, range, from))

    private suspend fun steps(range: TimeRangeFilter, from: Set<DataOrigin> = emptySet()): Long =
        totals(setOf(StepsRecord.COUNT_TOTAL), range, from)[StepsRecord.COUNT_TOTAL] ?: 0

    private suspend fun <T : Record> newest(type: KClass<T>, range: TimeRangeFilter, from: Set<DataOrigin> = emptySet()): T? =
        client.readRecords(ReadRecordsRequest(type, range, from, ascendingOrder = false, pageSize = 1)).records.firstOrNull()

    /** Every record of [type] in [range], up to about [max] (a watch can save thousands). */
    private suspend fun <T : Record> readAll(type: KClass<T>, range: TimeRangeFilter, max: Int = 10_000,
        pageSize: Int = 1000, oldestFirst: Boolean = false): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val page = client.readRecords(ReadRecordsRequest(type, range, ascendingOrder = oldestFirst, pageSize = pageSize, pageToken = token))
            out += page.records
            token = page.pageToken
        } while (token != null && out.size < max)
        return out
    }

    /** Heart rate, last night's sleep and blood oxygen for [date], side by side; parts not allowed or empty are null. */
    private suspend fun vitals(date: LocalDate, granted: Set<String>, zone: ZoneId): Vitals = bg {
        val range = range(date, zone)
        val error = AtomicReference<String?>()
        fun <T> part(type: KClass<out Record>, read: suspend () -> T?) = async {
            if (canRead(type) !in granted) null
            else runCatching { read() }.onFailure { error.set(it.javaClass.simpleName) }.getOrNull()
        }
        val heart = part(HeartRateRecord::class) { heart(date, range, canRead(RestingHeartRateRecord::class) in granted, zone) }
        val sleep = part(SleepSessionRecord::class) { sleep(date, zone) }
        val spo2 = part(OxygenSaturationRecord::class) {
            client.readRecords(ReadRecordsRequest(OxygenSaturationRecord::class, range)).records
                .map { it.percentage.value }.takeIf { it.isNotEmpty() }?.average()
        }
        Vitals(heart.await(), sleep.await(), spo2.await()).also { lastVitalsError = error.get() }
    }

    private suspend fun heart(date: LocalDate, range: TimeRangeFilter, resting: Boolean, zone: ZoneId): HeartDay? {
        val lowHigh = setOf(HeartRateRecord.BPM_MIN, HeartRateRecord.BPM_MAX)
        val day = totals(lowHigh, range)
        val min = day[HeartRateRecord.BPM_MIN] ?: return null
        val hours = arrayOfNulls<Pair<Long, Long>>(24)
        client.aggregateGroupByDuration(AggregateGroupByDurationRequest(lowHigh, range, Duration.ofHours(1))).forEach { g ->
            val h = Duration.between(date.startIn(zone), g.startTime).toHours().toInt()
            val lo = g.result[HeartRateRecord.BPM_MIN]
            val hi = g.result[HeartRateRecord.BPM_MAX]
            if (h in 0..23 && lo != null && hi != null) hours[h] = lo to hi
        }
        val rest = if (resting) totals(setOf(RestingHeartRateRecord.BPM_AVG), range)[RestingHeartRateRecord.BPM_AVG] else null
        return HeartDay(rest, min, day[HeartRateRecord.BPM_MAX], hours.toList())
    }

    /** The night that ended on [date]: the longest session from noon the day before that ends that day. */
    private suspend fun sleep(date: LocalDate, zone: ZoneId): Sleep? {
        val dayStart = date.startIn(zone)
        val dayEnd = date.plusDays(1).startIn(zone)
        val range = TimeRangeFilter.between(noonBefore(date, zone), minOf(dayEnd, Instant.now()))
        val r = client.readRecords(ReadRecordsRequest(SleepSessionRecord::class, range)).records
            .filter { !it.endTime.isBefore(dayStart) && it.endTime.isBefore(dayEnd) }
            .maxByOrNull { Duration.between(it.startTime, it.endTime) } ?: return null
        val (asleep, stages) = summary(r)
        return Sleep(r.startTime, r.endTime, asleep, stages, r.pkg)
    }

    private fun noonBefore(date: LocalDate, zone: ZoneId): Instant = date.minusDays(1).atTime(LocalTime.NOON).atZone(zone).toInstant()

    private fun summary(r: SleepSessionRecord) = sleepSummary(Duration.between(r.startTime, r.endTime).seconds,
        r.stages.map { StageSpan(it.stage, Duration.between(it.startTime, it.endTime).seconds) })

    /** Everything one day page shows. [granted] is the permission set the caller already has. Read side by side. */
    suspend fun day(date: LocalDate, granted: Set<String>, zone: ZoneId = ZoneId.systemDefault()): DayView = bg {
        val range = range(date, zone)
        val day = async {
            val r = totals(ACTIVITY + ExerciseSessionRecord.EXERCISE_DURATION_TOTAL, range)
            // Which apps wrote steps that day, and how many each counted on its own.
            val sources = r.dataOrigins.map { async { SourceSteps(it.packageName, steps(range, setOf(it))) } }
                .awaitAll().filter { it.steps > 0 }.sortedByDescending { it.steps }
            val a = activity(r)
            DayData(date, a.steps ?: 0, a.meters, a.activeKcal, a.totalKcal, r[ExerciseSessionRecord.EXERCISE_DURATION_TOTAL]?.toMinutes(), sources)
        }
        val workouts = async {
            client.readRecords(ReadRecordsRequest(ExerciseSessionRecord::class, range, ascendingOrder = false, pageSize = 50))
                .records.map { Workout(it.startTime, it.endTime, it.exerciseType, it.title, it.pkg) }
        }
        val vitals = async {
            val t = System.currentTimeMillis()
            vitals(date, granted, zone).also { lastVitalsMs = System.currentTimeMillis() - t }
        }
        val intake = async { runCatching { intake(range, granted) }.getOrNull() }
        DayView(day.await(), workouts.await(), vitals.await(), intake.await())
    }

    /** The day's water and food entries from every app; null when neither may be read. */
    private suspend fun intake(range: TimeRangeFilter, granted: Set<String>): Intake? {
        val canWater = canRead(HydrationRecord::class) in granted
        val canFood = canRead(NutritionRecord::class) in granted
        if (!canWater && !canFood) return null
        val water = if (!canWater) emptyList() else client.readRecords(ReadRecordsRequest(HydrationRecord::class, range, pageSize = 500))
            .records.map { WaterEntry(it.metadata.id, it.endTime, it.volume.inMilliliters, it.pkg) }
        val food = if (!canFood) emptyList() else client.readRecords(ReadRecordsRequest(NutritionRecord::class, range, pageSize = 500))
            .records.map { FoodEntry(it.metadata.id, it.startTime, it.name, it.energy?.inKilocalories, it.mealType, it.pkg) }
        return Intake(water, food.sortedBy { it.at })
    }

    /**
     * De-duplicated steps per day for the last [days] days, today last. Asked by point in time, like
     * [day], so both show the same number: by local time, a record saved with another time zone
     * lands on another day.
     */
    suspend fun history(days: Int, zone: ZoneId = ZoneId.systemDefault()): List<DaySteps> = bg {
        val today = LocalDate.now(zone)
        val first = today.minusDays(days - 1L)
        val plan = dayRuns(first, today, zone)
        val runs = plan.runs.map { (from, n) ->
            async {
                val range = TimeRangeFilter.between(from.startIn(zone), from.plusDays(n.toLong()).startIn(zone))
                client.aggregateGroupByDuration(AggregateGroupByDurationRequest(setOf(StepsRecord.COUNT_TOTAL), range, Duration.ofDays(1)))
                    .map { it.startTime.atZone(zone).toLocalDate() to (it.result[StepsRecord.COUNT_TOTAL] ?: 0L) }
            }
        }
        val single = plan.single.map { async { listOf(it to steps(range(it, zone))) } }
        val byDay = (runs + single).awaitAll().flatten().toMap()
        daysFrom(first, days).map { DaySteps(it, byDay[it] ?: 0) }
    }

    /** What the recording app measured during one workout. */
    suspend fun workoutStats(w: Workout): WorkoutStats = bg {
        activity(totals(ACTIVITY, TimeRangeFilter.between(w.start, w.end), setOf(DataOrigin(w.pkg))))
    }

    /** Today's de-duplicated steps (for the widget and the reminder, possibly in the background). */
    suspend fun stepsToday(zone: ZoneId = ZoneId.systemDefault()): Long = bg { steps(range(LocalDate.now(zone), zone)) }

    /** Weight readings from the last year (newest first) and the latest body fat; null when none or not allowed. */
    suspend fun body(granted: Set<String>): Body? = bg {
        if (canRead(WeightRecord::class) !in granted) return@bg null
        val year = lastDays(365)
        val weights = client.readRecords(ReadRecordsRequest(WeightRecord::class, year, ascendingOrder = false, pageSize = 1000)).records
        if (weights.isEmpty()) return@bg null
        val fat = if (canRead(BodyFatRecord::class) in granted) runCatching { newest(BodyFatRecord::class, year) }.getOrNull() else null
        Body(weights.map { WeightPoint(it.time, it.weight.inKilograms) }, weights.first().pkg, fat?.percentage?.value)
    }

    /** The newest height any app saved (height rarely changes, so look back ten years). */
    suspend fun height(granted: Set<String>): Height? = bg {
        if (canRead(HeightRecord::class) !in granted) null
        else newest(HeightRecord::class, lastDays(3653))?.let { Height(it.height.inMeters, it.pkg) }
    }

    /**
     * Daily HRV averages for the last 30 days; null when not allowed. With [last] (an earlier
     * read), days that were over by then are kept and only readings from the day before that
     * read onwards are read again.
     */
    suspend fun hrv(granted: Set<String>, last: HrvRead?, zone: ZoneId = ZoneId.systemDefault()): HrvRead? = bg {
        if (canRead(HeartRateVariabilityRmssdRecord::class) !in granted) return@bg null
        val now = Instant.now()
        val today = LocalDate.now(zone)
        val windowStart = now.minus(Duration.ofDays(30))
        val oldest = windowStart.atZone(zone).toLocalDate()
        val from = hrvReadFrom(last, today, oldest)
        val start = from?.let { maxOf(it.startIn(zone), windowStart) } ?: windowStart
        val records = readAll(HeartRateVariabilityRmssdRecord::class, TimeRangeFilter.between(start, now), max = 50_000, pageSize = 5000, oldestFirst = true)
        val fresh = dailyHrv(records.map { HrvPoint(it.time, it.heartRateVariabilityMillis) }, zone)
        val pkg = records.maxByOrNull { it.time }?.pkg
        if (from == null || last == null) HrvRead(today, fresh, pkg)
        else HrvRead(today, mergeHrv(last.days, fresh, from, oldest), pkg ?: last.pkg)
    }

    /**
     * For each type: is it allowed, and the newest record in the last 30 days with the app that
     * wrote it. When another app wrote the newest one, also Samsung Health's newest, which answers
     * "does Samsung Health share this at all?" even while, say, OpenPad wrote the latest steps.
     */
    suspend fun inventory(): List<TypeStatus> = bg {
        val granted = granted()
        val range = lastDays(30)
        TYPES.map { (name, type) ->
            async {
                if (canRead(type) !in granted) return@async TypeStatus(name, false, null, null)
                suspend fun last(from: Set<DataOrigin>) = runCatching { newest(type, range, from) }.getOrNull()
                val r = last(emptySet())
                val samsung = if (r == null || r.pkg == SAMSUNG_HEALTH) r else last(setOf(DataOrigin(SAMSUNG_HEALTH)))
                TypeStatus(name, true, r?.let(::recordTime), r?.pkg, samsung?.let(::recordTime))
            }
        }.awaitAll()
    }

    /** Walks and nights for the weekly summary (its steps and weight are read already). */
    suspend fun span(w: WeekSpan, granted: Set<String>, zone: ZoneId = ZoneId.systemDefault()): WeekReads = bg {
        val first = w.before.first()
        val end = w.days.last().plusDays(1).startIn(zone)
        // Without the history permission older records are missing, which isn't "none recorded".
        if (HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY !in granted && first.isBefore(LocalDate.now(zone).minusDays(29)))
            return@bg WeekReads(null, null)
        val walks = async {
            readAll(ExerciseSessionRecord::class, TimeRangeFilter.between(first.startIn(zone), end))
                .filter { isWalk(it.exerciseType) }.map { WalkSpan(it.startTime, it.endTime) }
        }
        val nights = async {
            if (canRead(SleepSessionRecord::class) !in granted) null
            // From noon the day before, so the first night is whole.
            else nights(readAll(SleepSessionRecord::class, TimeRangeFilter.between(noonBefore(first, zone), end))
                .map { SleepSpan(it.startTime, it.endTime, summary(it).first) }, zone)
        }
        WeekReads(walks.await(), nights.await())
    }

    /**
     * Apps that shared a kind of data regularly over the last [RHYTHM_DAYS] days and then stopped.
     * Totals per day and app rather than records (heart rate alone would be tens of thousands).
     * A kind that can't be read is skipped: no answer isn't "stopped".
     */
    suspend fun stoppedSources(granted: Set<String>, zone: ZoneId = ZoneId.systemDefault()): List<Stopped> = bg {
        val today = LocalDate.now(zone)
        val first = today.minusDays(RHYTHM_DAYS - 1L)
        val found = Kind.entries.filter { canRead(it.type) in granted }.map { k ->
            async {
                attempt { daysByApp(k, first, today, zone) }.getOrDefault(emptyMap())
                    .filterKeys { it != ctx.packageName } // own steps have their own check in Settings
                    .map { (pkg, days) -> Triple(k, pkg, days) }
            }
        }.awaitAll().flatten()
        // By name, not package: "This phone" can come back under a new id.
        val byName = found.groupBy { it.first to sourceName(it.second) }
        fun sources(extra: Map<Pair<Kind, String>, LocalDate> = emptyMap()) =
            byName.map { (key, l) -> SourceDays(key.first, key.second, l.flatMap { it.third }.toSet() + setOfNotNull(extra[key])) }
        // Totals leave out apps missing from Health Connect's priority list, so check the records themselves.
        val newest = HashMap<Pair<Kind, String>, LocalDate>()
        val unsure = HashSet<Pair<Kind, String>>()
        findStopped(sources(), today).forEach { s ->
            val key = s.kind to s.source
            val apps = byName.getValue(key).map { DataOrigin(it.second) }.toSet()
            attempt { newest(s.kind.type, TimeRangeFilter.between(s.last.startIn(zone), Instant.now()), apps) }
                .onSuccess { r -> if (r != null) newest[key] = recordTime(r).atZone(zone).toLocalDate() }
                .onFailure { unsure += key }
        }
        findStopped(sources(newest), today).filter { (it.kind to it.source) !in unsure }
    }

    private val Kind.type get() = TYPES.getValue(label)

    /** Days with data of one kind, per package. */
    private suspend fun daysByApp(k: Kind, first: LocalDate, today: LocalDate, zone: ZoneId): Map<String, Set<LocalDate>> {
        val metric = when (k) {
            Kind.STEPS -> StepsRecord.COUNT_TOTAL
            Kind.HEART -> HeartRateRecord.BPM_AVG
            Kind.SLEEP -> SleepSessionRecord.SLEEP_DURATION_TOTAL
            Kind.WORKOUTS -> ExerciseSessionRecord.EXERCISE_DURATION_TOTAL
            Kind.WEIGHT -> WeightRecord.WEIGHT_AVG
            // Health Connect has no totals for it.
            Kind.SPO2 -> return readAll(OxygenSaturationRecord::class, TimeRangeFilter.between(first.startIn(zone), Instant.now()))
                .groupBy { it.pkg }.mapValues { (_, l) -> l.map { it.time.atZone(zone).toLocalDate() }.toSet() }
        }
        val range = TimeRangeFilter.between(first.atStartOfDay(), today.plusDays(1).atStartOfDay())
        return totals(setOf(metric), range).dataOrigins.associate { o ->
            o.packageName to client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(setOf(metric), range, Period.ofDays(1), setOf(o)))
                .filter { it.result[metric] != null }.map { it.startTime.toLocalDate() }.toSet()
        }
    }

    // Health Connect's IntervalRecord / InstantaneousRecord are internal: name the types we list.
    private fun recordTime(r: Record): Instant = when (r) {
        is StepsRecord -> r.endTime
        is DistanceRecord -> r.endTime
        is ActiveCaloriesBurnedRecord -> r.endTime
        is TotalCaloriesBurnedRecord -> r.endTime
        is ExerciseSessionRecord -> r.endTime
        is HeartRateRecord -> r.endTime
        is SleepSessionRecord -> r.endTime
        is RestingHeartRateRecord -> r.time
        is OxygenSaturationRecord -> r.time
        is HeartRateVariabilityRmssdRecord -> r.time
        is WeightRecord -> r.time
        is BodyFatRecord -> r.time
        is HeightRecord -> r.time
        is HydrationRecord -> r.endTime
        is NutritionRecord -> r.endTime
        else -> Instant.EPOCH
    }

    private fun offset(at: Instant, zone: ZoneId = ZoneId.systemDefault()) = zone.rules.getOffset(at)

    /** Save one record and return its id. */
    private suspend fun insert(r: Record): String = client.insertRecords(listOf(r)).recordIdsList.first()

    /** Log a drink now (a one-minute span ending now, as Health Connect wants a start and an end). */
    suspend fun saveWater(ml: Double): WaterEntry {
        val now = Instant.now()
        val id = insert(HydrationRecord(now.minusSeconds(60), offset(now), now, offset(now), Volume.milliliters(ml), Metadata.manualEntry()))
        return WaterEntry(id, now, ml, ctx.packageName)
    }

    suspend fun saveFood(name: String?, kcal: Double?, meal: Int): FoodEntry {
        val now = Instant.now()
        val start = now.minusSeconds(60)
        val id = insert(NutritionRecord(startTime = start, startZoneOffset = offset(now), endTime = now, endZoneOffset = offset(now),
            metadata = Metadata.manualEntry(), energy = kcal?.let { Energy.kilocalories(it) }, name = name, mealType = meal))
        return FoodEntry(id, start, name, kcal, meal, ctx.packageName)
    }

    /** Remove an entry OpenHealth saved (Health Connect refuses other apps' entries). */
    suspend fun deleteWater(id: String) = client.deleteRecords(HydrationRecord::class, listOf(id), emptyList())
    suspend fun deleteFood(id: String) = client.deleteRecords(NutritionRecord::class, listOf(id), emptyList())

    suspend fun saveHeight(meters: Double) {
        val now = Instant.now()
        insert(HeightRecord(time = now, zoneOffset = offset(now), height = Length.meters(meters), metadata = Metadata.manualEntry()))
    }

    suspend fun saveWeight(kg: Double) {
        val now = Instant.now()
        insert(WeightRecord(time = now, zoneOffset = offset(now), weight = Mass.kilograms(kg), metadata = Metadata.manualEntry()))
    }

    /**
     * Save steps from the phone's own step counter (opt-in), marked as recorded automatically
     * by this phone. The id comes from the start time, so saving a span again replaces it.
     */
    suspend fun savePhoneSteps(spans: List<StepSpan>, zone: ZoneId = ZoneId.systemDefault()) {
        if (spans.isEmpty()) return
        val device = Device(type = Device.TYPE_PHONE, manufacturer = Build.MANUFACTURER, model = Build.MODEL)
        client.insertRecords(spans.map { s ->
            val from = Instant.ofEpochMilli(s.from)
            val to = Instant.ofEpochMilli(s.to)
            StepsRecord(startTime = from, startZoneOffset = offset(from, zone), endTime = to, endZoneOffset = offset(to, zone),
                count = s.steps, metadata = Metadata.autoRecorded(device, "phonesteps-${s.from}", s.to))
        })
    }
}
