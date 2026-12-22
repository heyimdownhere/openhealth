// Reads steps, distance, calories, workouts, watch and body data from Health Connect
// (written by Samsung Health, OpenPad and others). OpenHealth writes what you type in
// (height, weight, water, food) and, only if you turn it on, the phone's own steps.
package app.openhealth.data

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Volume
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import kotlin.reflect.KClass
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import java.time.Duration
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext

class HealthRepo(private val ctx: Context) {
    private val client by lazy { HealthConnectClient.getOrCreate(ctx) }

    val available: Boolean
        get() = HealthConnectClient.getSdkStatus(ctx) == HealthConnectClient.SDK_AVAILABLE

    companion object {
        /** Needed for the app to work at all. */
        val CORE: Set<String> = setOf(
            HealthPermission.getReadPermission(StepsRecord::class),
            HealthPermission.getReadPermission(DistanceRecord::class),
            HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
            HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
            HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        )

        /** Watch data (heart rate, sleep, blood oxygen): optional, shown when allowed. */
        val WATCH: Set<String> = setOf(
            HealthPermission.getReadPermission(HeartRateRecord::class),
            HealthPermission.getReadPermission(RestingHeartRateRecord::class),
            HealthPermission.getReadPermission(SleepSessionRecord::class),
            HealthPermission.getReadPermission(OxygenSaturationRecord::class),
        )

        /** Heart rate variability from a watch, for the stress / recovery trend: optional. */
        val HRV: Set<String> = setOf(HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class))

        /** Weight and body fat (Samsung Health writes the watch's body composition readings): optional. */
        val BODY: Set<String> = setOf(
            HealthPermission.getReadPermission(WeightRecord::class),
            HealthPermission.getReadPermission(BodyFatRecord::class),
        )

        /** Height and weight you enter: read height, and save both so every app (OpenPad, Samsung Health) can use them. */
        val PROFILE: Set<String> = setOf(
            HealthPermission.getReadPermission(HeightRecord::class),
            HealthPermission.getWritePermission(HeightRecord::class),
            HealthPermission.getWritePermission(WeightRecord::class),
        )

        /** Water and food you log: read them (from any app) and save your own entries. */
        val LOG: Set<String> = setOf(
            HealthPermission.getReadPermission(HydrationRecord::class),
            HealthPermission.getWritePermission(HydrationRecord::class),
            HealthPermission.getReadPermission(NutritionRecord::class),
            HealthPermission.getWritePermission(NutritionRecord::class),
        )
        val WATER_WRITE: Set<String> = setOf(HealthPermission.getReadPermission(HydrationRecord::class), HealthPermission.getWritePermission(HydrationRecord::class))
        /** Own phone step counting (opt-in): save the phone's steps. */
        val STEPS_WRITE: Set<String> = setOf(HealthPermission.getWritePermission(StepsRecord::class))
        val FOOD_WRITE: Set<String> = setOf(HealthPermission.getReadPermission(NutritionRecord::class), HealthPermission.getWritePermission(NutritionRecord::class))

        /** Every type the data check lists, in the order shown. */
        val TYPES: List<Pair<String, KClass<out Record>>> = listOf(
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

        /** Whether [granted] lets the app work at all. */
        fun hasAccess(granted: Set<String>): Boolean = granted.containsAll(CORE)
    }

    private fun feature(f: Int) = runCatching {
        client.features.getFeatureStatus(f) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
    }.getOrDefault(false)

    /**
     * Everything to ask for: [CORE], plus, where this phone's Health Connect has them,
     * reading older than 30 days (for paging back through days) and reading in the
     * background (so the home-screen widget stays current).
     */
    fun permissions(): Set<String> = buildSet {
        addAll(CORE)
        addAll(WATCH)
        addAll(HRV)
        addAll(BODY)
        addAll(PROFILE)
        addAll(LOG)
        if (feature(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY)) add(HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY)
        if (feature(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND)) add(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND)
    }

    /** How long the last vitals read took (for the troubleshooting log). */
    @Volatile var lastVitalsMs = 0L
    @Volatile var lastVitalsError: String? = null

    suspend fun granted(): Set<String> = bg { client.permissionController.getGrantedPermissions() }

    /**
     * Health Connect calls and turning records into the app's data run off the main thread
     * (an HRV read alone can be tens of thousands of records); callers get the result back on theirs.
     */
    private suspend fun <T> bg(block: suspend CoroutineScope.() -> T): T = withContext(Dispatchers.Default, block)

    /** Heart rate, last night's sleep and blood oxygen for [date]; parts not allowed or empty are null. */
    suspend fun vitals(date: LocalDate, granted: Set<String>, zone: ZoneId = ZoneId.systemDefault()): Vitals = bg {
        val range = range(date, zone)
        fun ok(r: kotlin.reflect.KClass<out androidx.health.connect.client.records.Record>) =
            HealthPermission.getReadPermission(r) in granted
        // Heart rate, sleep and blood oxygen are independent: read them side by side.
        val heart = async { if (!ok(HeartRateRecord::class)) null else runCatching {
            val a = client.aggregate(AggregateRequest(setOf(HeartRateRecord.BPM_MIN, HeartRateRecord.BPM_MAX, HeartRateRecord.BPM_AVG), range))
            val min = a[HeartRateRecord.BPM_MIN] ?: return@runCatching null
            val start = date.atStartOfDay(zone).toInstant()
            val hours = arrayOfNulls<Pair<Long, Long>>(24)
            client.aggregateGroupByDuration(AggregateGroupByDurationRequest(
                setOf(HeartRateRecord.BPM_MIN, HeartRateRecord.BPM_MAX), range, Duration.ofHours(1),
            )).forEach { g ->
                val h = Duration.between(start, g.startTime).toHours().toInt()
                val lo = g.result[HeartRateRecord.BPM_MIN]; val hi = g.result[HeartRateRecord.BPM_MAX]
                if (h in 0..23 && lo != null && hi != null) hours[h] = lo to hi
            }
            val resting = if (!ok(RestingHeartRateRecord::class)) null else
                client.aggregate(AggregateRequest(setOf(RestingHeartRateRecord.BPM_AVG), range))[RestingHeartRateRecord.BPM_AVG]
            HeartDay(resting, min, a[HeartRateRecord.BPM_MAX], a[HeartRateRecord.BPM_AVG], hours.toList())
        }.onFailure { lastVitalsError = it.javaClass.simpleName }.getOrNull() }
        val sleep = async { if (!ok(SleepSessionRecord::class)) null else runCatching {
            // The night that ended on this day: sessions from the evening before, ending today.
            val from = date.minusDays(1).atTime(12, 0).atZone(zone).toInstant()
            val dayStart = date.atStartOfDay(zone).toInstant()
            val dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant()
            client.readRecords(ReadRecordsRequest(SleepSessionRecord::class, TimeRangeFilter.between(from, minOf(dayEnd, Instant.now()))))
                .records.filter { !it.endTime.isBefore(dayStart) && it.endTime.isBefore(dayEnd) }
                .maxByOrNull { Duration.between(it.startTime, it.endTime) }
                ?.let { r ->
                    val (asleep, stages) = sleepSummary(Duration.between(r.startTime, r.endTime).seconds,
                        r.stages.map { StageSpan(it.stage, Duration.between(it.startTime, it.endTime).seconds) })
                    Sleep(r.startTime, r.endTime, asleep, stages, r.metadata.dataOrigin.packageName)
                }
        }.onFailure { lastVitalsError = it.javaClass.simpleName }.getOrNull() }
        val spo2 = async { if (!ok(OxygenSaturationRecord::class)) null else runCatching {
            client.readRecords(ReadRecordsRequest(OxygenSaturationRecord::class, range)).records
                .map { it.percentage.value }.takeIf { it.isNotEmpty() }?.average()
        }.onFailure { lastVitalsError = it.javaClass.simpleName }.getOrNull() }
        Vitals(heart.await(), sleep.await(), spo2.await())
    }

    private fun range(date: LocalDate, zone: ZoneId): TimeRangeFilter {
        val start = date.atStartOfDay(zone).toInstant()
        val end = minOf(date.plusDays(1).atStartOfDay(zone).toInstant(), Instant.now())
        return TimeRangeFilter.between(start, maxOf(start, end))
    }

    /**
     * Everything one day page shows. [granted] is the permission set the caller already has.
     * The totals, workouts, watch data and water / food are independent: read side by side.
     */
    suspend fun day(date: LocalDate, granted: Set<String>, zone: ZoneId = ZoneId.systemDefault()): DayView = bg {
        val range = range(date, zone)
        val day = async {
            val r = client.aggregate(AggregateRequest(
                setOf(StepsRecord.COUNT_TOTAL, DistanceRecord.DISTANCE_TOTAL, ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL,
                    TotalCaloriesBurnedRecord.ENERGY_TOTAL, ExerciseSessionRecord.EXERCISE_DURATION_TOTAL),
                range,
            ))
            // Which apps wrote steps that day, and how many each counted on its own.
            val sources = r.dataOrigins.map { o ->
                async {
                    val n = client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), range, setOf(DataOrigin(o.packageName))))
                    SourceSteps(o.packageName, n[StepsRecord.COUNT_TOTAL] ?: 0)
                }
            }.awaitAll().filter { it.steps > 0 }.sortedByDescending { it.steps }
            DayData(
                date = date,
                steps = r[StepsRecord.COUNT_TOTAL] ?: 0,
                meters = r[DistanceRecord.DISTANCE_TOTAL]?.inMeters,
                activeKcal = r[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.inKilocalories,
                totalKcal = r[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.inKilocalories,
                workoutMinutes = r[ExerciseSessionRecord.EXERCISE_DURATION_TOTAL]?.toMinutes(),
                sources = sources,
            )
        }
        val workouts = async {
            client.readRecords(ReadRecordsRequest(ExerciseSessionRecord::class, range, ascendingOrder = false, pageSize = 50))
                .records.map { Workout(it.startTime, it.endTime, it.exerciseType, it.title, it.metadata.dataOrigin.packageName) }
        }
        val vitals = async {
            val t = System.currentTimeMillis()
            vitals(date, granted, zone).also { lastVitalsMs = System.currentTimeMillis() - t }
        }
        val intake = async { runCatching { intake(date, granted, zone) }.getOrNull() }
        DayView(day.await(), workouts.await(), vitals.await(), intake.await())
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
        val metric = setOf(StepsRecord.COUNT_TOTAL)
        val runs = plan.runs.map { (from, n) ->
            async {
                client.aggregateGroupByDuration(AggregateGroupByDurationRequest(metric,
                    TimeRangeFilter.between(from.atStartOfDay(zone).toInstant(), from.plusDays(n.toLong()).atStartOfDay(zone).toInstant()), Duration.ofDays(1)))
                    .map { it.startTime.atZone(zone).toLocalDate() to (it.result[StepsRecord.COUNT_TOTAL] ?: 0L) }
            }
        }
        val single = plan.single.map { d -> async { listOf(d to (client.aggregate(AggregateRequest(metric, range(d, zone)))[StepsRecord.COUNT_TOTAL] ?: 0L)) } }
        val byDay = (runs + single).awaitAll().flatten().toMap()
        (0 until days.toLong()).map { first.plusDays(it) }.map { DaySteps(it, byDay[it] ?: 0) }
    }

    /** What the recording app measured during one workout. */
    suspend fun workoutStats(w: Workout): WorkoutStats = bg {
        val r = client.aggregate(AggregateRequest(
            setOf(StepsRecord.COUNT_TOTAL, DistanceRecord.DISTANCE_TOTAL, ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL,
                TotalCaloriesBurnedRecord.ENERGY_TOTAL),
            TimeRangeFilter.between(w.start, w.end), setOf(DataOrigin(w.pkg)),
        ))
        WorkoutStats(
            steps = r[StepsRecord.COUNT_TOTAL],
            meters = r[DistanceRecord.DISTANCE_TOTAL]?.inMeters,
            activeKcal = r[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.inKilocalories,
            totalKcal = r[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.inKilocalories,
        )
    }

    /** Today's de-duplicated steps (used by the widget, possibly in the background). */
    suspend fun stepsToday(zone: ZoneId = ZoneId.systemDefault()): Long = bg {
        val r = client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), range(LocalDate.now(zone), zone)))
        r[StepsRecord.COUNT_TOTAL] ?: 0
    }

    /** Weight readings from the last year (newest first) and the latest body fat; null when none or not allowed. */
    suspend fun body(granted: Set<String>): Body? = bg {
        if (HealthPermission.getReadPermission(WeightRecord::class) !in granted) return@bg null
        val now = Instant.now()
        val year = TimeRangeFilter.between(now.minus(Duration.ofDays(365)), now)
        val weights = client.readRecords(ReadRecordsRequest(WeightRecord::class, year, ascendingOrder = false, pageSize = 1000)).records
        val first = weights.firstOrNull() ?: return@bg null
        val fat = if (HealthPermission.getReadPermission(BodyFatRecord::class) !in granted) null else runCatching {
            client.readRecords(ReadRecordsRequest(BodyFatRecord::class, year, ascendingOrder = false, pageSize = 1)).records.firstOrNull()
        }.getOrNull()
        Body(weights.map { WeightPoint(it.time, it.weight.inKilograms) }, first.metadata.dataOrigin.packageName,
            fat?.percentage?.value, fat?.time)
    }

    /**
     * Daily HRV averages for the last 30 days; null when not allowed. With [last] (an earlier
     * read), days that were over by then are kept and only readings from the day before that
     * read onwards are read again.
     */
    suspend fun hrv(granted: Set<String>, last: HrvRead? = null, zone: ZoneId = ZoneId.systemDefault()): HrvRead? = bg {
        if (HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class) !in granted) return@bg null
        val now = Instant.now()
        val today = LocalDate.now(zone)
        val windowStart = now.minus(Duration.ofDays(30))
        val oldest = windowStart.atZone(zone).toLocalDate()
        val from = hrvReadFrom(last, today, oldest)
        val start = from?.let { maxOf(it.atStartOfDay(zone).toInstant(), windowStart) } ?: windowStart
        val range = TimeRangeFilter.between(start, now)
        val records = mutableListOf<HeartRateVariabilityRmssdRecord>()
        var token: String? = null
        do { // a watch can save a reading every few minutes: read every page (bounded)
            val page = client.readRecords(ReadRecordsRequest(HeartRateVariabilityRmssdRecord::class, range, pageSize = 5000, pageToken = token))
            records += page.records
            token = page.pageToken
        } while (token != null && records.size < 50_000)
        val fresh = dailyHrv(records.map { HrvPoint(it.time, it.heartRateVariabilityMillis) }, zone)
        val pkg = records.maxByOrNull { it.time }?.metadata?.dataOrigin?.packageName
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
        val now = Instant.now()
        val range = TimeRangeFilter.between(now.minus(Duration.ofDays(30)), now)
        suspend fun newest(type: KClass<out Record>, from: Set<DataOrigin> = emptySet()) = runCatching {
            client.readRecords(ReadRecordsRequest(type, range, dataOriginFilter = from, ascendingOrder = false, pageSize = 1)).records.firstOrNull()
        }.getOrNull()
        TYPES.map { (name, type) ->
            async {
                if (HealthPermission.getReadPermission(type) !in granted) return@async TypeStatus(name, false, null, null)
                val r = newest(type)
                val pkg = r?.metadata?.dataOrigin?.packageName
                val samsung = when {
                    r == null -> null
                    pkg == SAMSUNG_HEALTH -> recordTime(r)
                    else -> newest(type, setOf(DataOrigin(SAMSUNG_HEALTH)))?.let(::recordTime)
                }
                TypeStatus(name, true, r?.let(::recordTime), pkg, samsung)
            }
        }.awaitAll()
    }

    /** Every record of [type] in [range], newest first, up to [max] (a watch can save thousands). */
    private suspend fun <T : Record> readAll(type: KClass<T>, range: TimeRangeFilter, max: Int = 10_000): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val page = client.readRecords(ReadRecordsRequest(type, range, ascendingOrder = false, pageSize = 1000, pageToken = token))
            out += page.records
            token = page.pageToken
        } while (token != null && out.size < max)
        return out
    }

    /** Walks and nights for the weekly summary (its steps and weight are read already). */
    suspend fun span(w: WeekSpan, granted: Set<String>, zone: ZoneId = ZoneId.systemDefault()): WeekReads = bg {
        val first = w.before.first()
        val end = w.days.last().plusDays(1).atStartOfDay(zone).toInstant()
        // Without the history permission older records are missing, which isn't "none recorded".
        if (HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY !in granted && first.isBefore(LocalDate.now(zone).minusDays(29)))
            return@bg WeekReads(null, null)
        val walks = async {
            readAll(ExerciseSessionRecord::class, TimeRangeFilter.between(first.atStartOfDay(zone).toInstant(), end))
                .filter { isWalk(it.exerciseType) }.map { WalkSpan(it.startTime, it.endTime) }
        }
        val nights = async {
            if (HealthPermission.getReadPermission(SleepSessionRecord::class) !in granted) null
            // From noon the day before, so the first night is whole.
            else nights(readAll(SleepSessionRecord::class, TimeRangeFilter.between(first.minusDays(1).atTime(12, 0).atZone(zone).toInstant(), end)).map { r ->
                SleepSpan(r.startTime, r.endTime, sleepSummary(Duration.between(r.startTime, r.endTime).seconds,
                    r.stages.map { StageSpan(it.stage, Duration.between(it.startTime, it.endTime).seconds) }).first)
            }, zone)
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
        val local = TimeRangeFilter.between(first.atStartOfDay(), today.plusDays(1).atStartOfDay())
        fun type(k: Kind): KClass<out Record> = when (k) {
            Kind.STEPS -> StepsRecord::class
            Kind.HEART -> HeartRateRecord::class
            Kind.SLEEP -> SleepSessionRecord::class
            Kind.SPO2 -> OxygenSaturationRecord::class
            Kind.WORKOUTS -> ExerciseSessionRecord::class
            Kind.WEIGHT -> WeightRecord::class
        }
        /** Days with data per package. */
        suspend fun byApp(k: Kind): Map<String, Set<LocalDate>> {
            val metric = when (k) {
                Kind.STEPS -> StepsRecord.COUNT_TOTAL
                Kind.HEART -> HeartRateRecord.BPM_AVG
                Kind.SLEEP -> SleepSessionRecord.SLEEP_DURATION_TOTAL
                Kind.WORKOUTS -> ExerciseSessionRecord.EXERCISE_DURATION_TOTAL
                Kind.WEIGHT -> WeightRecord.WEIGHT_AVG
                Kind.SPO2 -> return readAll(OxygenSaturationRecord::class, // Health Connect has no totals for it
                    TimeRangeFilter.between(first.atStartOfDay(zone).toInstant(), Instant.now()))
                    .groupBy { it.metadata.dataOrigin.packageName }.mapValues { (_, l) -> l.map { it.time.atZone(zone).toLocalDate() }.toSet() }
            }
            return client.aggregate(AggregateRequest(setOf(metric), local)).dataOrigins.associate { o ->
                o.packageName to client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(setOf(metric), local, Period.ofDays(1), setOf(o)))
                    .filter { it.result[metric] != null }.map { it.startTime.toLocalDate() }.toSet()
            }
        }
        val found = Kind.entries.filter { HealthPermission.getReadPermission(type(it)) in granted }.map { k ->
            async {
                try { byApp(k).filterKeys { it != ctx.packageName }.map { (pkg, days) -> Triple(k, pkg, days) } } // own steps have their own check in Settings
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { emptyList() }
            }
        }.awaitAll().flatten()
        // By name, not package: "This phone" can come back under a new id.
        fun sources(extra: Map<Pair<Kind, String>, LocalDate> = emptyMap()) = found.groupBy { it.first to sourceName(it.second) }
            .map { (key, l) -> SourceDays(key.first, key.second, l.flatMap { it.third }.toSet() + setOfNotNull(extra[key])) }
        val suspects = findStopped(sources(), today)
        if (suspects.isEmpty()) return@bg suspects
        // Totals leave out apps missing from Health Connect's priority list, so check the records themselves.
        val newest = HashMap<Pair<Kind, String>, LocalDate>()
        val unsure = HashSet<Pair<Kind, String>>()
        suspects.forEach { s ->
            val key = s.kind to s.source
            val apps = found.filter { it.first == s.kind && sourceName(it.second) == s.source }.map { DataOrigin(it.second) }.toSet()
            try {
                client.readRecords(ReadRecordsRequest(type(s.kind), TimeRangeFilter.between(s.last.atStartOfDay(zone).toInstant(), Instant.now()),
                    dataOriginFilter = apps, ascendingOrder = false, pageSize = 1)).records.firstOrNull()
                    ?.let { newest[key] = recordTime(it).atZone(zone).toLocalDate() }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { unsure += key }
        }
        findStopped(sources(newest), today).filter { (it.kind to it.source) !in unsure }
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

    /** The newest height any app saved (height rarely changes, so look back ten years). */
    suspend fun height(granted: Set<String>): Height? = bg {
        if (HealthPermission.getReadPermission(HeightRecord::class) !in granted) return@bg null
        val now = Instant.now()
        client.readRecords(ReadRecordsRequest(HeightRecord::class,
            TimeRangeFilter.between(now.minus(Duration.ofDays(3653)), now), ascendingOrder = false, pageSize = 1))
            .records.firstOrNull()?.let { Height(it.height.inMeters, it.metadata.dataOrigin.packageName) }
    }

    /** The day's water and food entries from every app; null when neither may be read. */
    suspend fun intake(date: LocalDate, granted: Set<String>, zone: ZoneId = ZoneId.systemDefault()): Intake? = bg {
        val canWater = HealthPermission.getReadPermission(HydrationRecord::class) in granted
        val canFood = HealthPermission.getReadPermission(NutritionRecord::class) in granted
        if (!canWater && !canFood) return@bg null
        val range = range(date, zone)
        val water = if (!canWater) emptyList() else client.readRecords(ReadRecordsRequest(HydrationRecord::class, range, pageSize = 500))
            .records.map { WaterEntry(it.metadata.id, it.endTime, it.volume.inMilliliters, it.metadata.dataOrigin.packageName) }
        val food = if (!canFood) emptyList() else client.readRecords(ReadRecordsRequest(NutritionRecord::class, range, pageSize = 500))
            .records.map { FoodEntry(it.metadata.id, it.startTime, it.name, it.energy?.inKilocalories, it.mealType, it.metadata.dataOrigin.packageName) }
        Intake(canWater, canFood, water, food.sortedBy { it.at })
    }

    /** Log a drink now (a one-minute span ending now, as Health Connect wants a start and an end). */
    suspend fun saveWater(ml: Double): WaterEntry {
        val now = Instant.now(); val start = now.minusSeconds(60)
        val off = ZoneId.systemDefault().rules.getOffset(now)
        val id = client.insertRecords(listOf(HydrationRecord(start, off, now, off, Volume.milliliters(ml), Metadata.manualEntry()))).recordIdsList.first()
        return WaterEntry(id, now, ml, ctx.packageName)
    }

    suspend fun saveFood(name: String?, kcal: Double?, meal: Int): FoodEntry {
        val now = Instant.now(); val start = now.minusSeconds(60)
        val off = ZoneId.systemDefault().rules.getOffset(now)
        val id = client.insertRecords(listOf(NutritionRecord(startTime = start, startZoneOffset = off, endTime = now, endZoneOffset = off,
            metadata = Metadata.manualEntry(), energy = kcal?.let { Energy.kilocalories(it) }, name = name, mealType = meal))).recordIdsList.first()
        return FoodEntry(id, start, name, kcal, meal, ctx.packageName)
    }

    /** Remove an entry OpenHealth saved (Health Connect refuses other apps' entries). */
    suspend fun deleteWater(id: String) = client.deleteRecords(HydrationRecord::class, listOf(id), emptyList())
    suspend fun deleteFood(id: String) = client.deleteRecords(NutritionRecord::class, listOf(id), emptyList())

    /**
     * Save steps from the phone's own step counter (opt-in), marked as recorded automatically
     * by this phone. The id comes from the start time, so saving a span again replaces it.
     */
    suspend fun savePhoneSteps(spans: List<StepSpan>, zone: ZoneId = ZoneId.systemDefault()) {
        if (spans.isEmpty()) return
        val device = Device(type = Device.TYPE_PHONE, manufacturer = android.os.Build.MANUFACTURER, model = android.os.Build.MODEL)
        client.insertRecords(spans.map { s ->
            val from = Instant.ofEpochMilli(s.from); val to = Instant.ofEpochMilli(s.to)
            StepsRecord(startTime = from, startZoneOffset = zone.rules.getOffset(from), endTime = to, endZoneOffset = zone.rules.getOffset(to),
                count = s.steps, metadata = Metadata.autoRecorded(device, "phonesteps-${s.from}", s.to))
        })
    }

    /** Save what the user typed in, marked as entered by hand. */
    suspend fun saveHeight(meters: Double) {
        val now = Instant.now()
        client.insertRecords(listOf(HeightRecord(time = now, zoneOffset = ZoneId.systemDefault().rules.getOffset(now),
            height = Length.meters(meters), metadata = Metadata.manualEntry())))
    }

    suspend fun saveWeight(kg: Double) {
        val now = Instant.now()
        client.insertRecords(listOf(WeightRecord(time = now, zoneOffset = ZoneId.systemDefault().rules.getOffset(now),
            weight = Mass.kilograms(kg), metadata = Metadata.manualEntry())))
    }
}
