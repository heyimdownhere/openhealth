// Reads from Health Connect only (phase 1): steps, distance, calories and
// workouts written by Samsung Health (phone + Galaxy Watch), OpenPad and others.
// OpenHealth writes nothing, so it can't add a second copy of anything.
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
        if (feature(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY)) add(HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY)
        if (feature(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND)) add(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND)
    }

    /** How long the last vitals read took (for the troubleshooting log). */
    @Volatile var lastVitalsMs = 0L
    @Volatile var lastVitalsError: String? = null

    suspend fun granted(): Set<String> = client.permissionController.getGrantedPermissions()

    suspend fun hasAccess(): Boolean = granted().containsAll(CORE)

    /** Heart rate, last night's sleep and blood oxygen for [date]; parts not allowed or empty are null. */
    suspend fun vitals(date: LocalDate, granted: Set<String>, zone: ZoneId = ZoneId.systemDefault()): Vitals {
        val range = range(date, zone)
        fun ok(r: kotlin.reflect.KClass<out androidx.health.connect.client.records.Record>) =
            HealthPermission.getReadPermission(r) in granted
        val heart = if (!ok(HeartRateRecord::class)) null else runCatching {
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
        }.onFailure { lastVitalsError = it.javaClass.simpleName }.getOrNull()
        val sleep = if (!ok(SleepSessionRecord::class)) null else runCatching {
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
        }.onFailure { lastVitalsError = it.javaClass.simpleName }.getOrNull()
        val spo2 = if (!ok(OxygenSaturationRecord::class)) null else runCatching {
            client.readRecords(ReadRecordsRequest(OxygenSaturationRecord::class, range)).records
                .map { it.percentage.value }.takeIf { it.isNotEmpty() }?.average()
        }.onFailure { lastVitalsError = it.javaClass.simpleName }.getOrNull()
        return Vitals(heart, sleep, spo2)
    }

    private fun range(date: LocalDate, zone: ZoneId): TimeRangeFilter {
        val start = date.atStartOfDay(zone).toInstant()
        val end = minOf(date.plusDays(1).atStartOfDay(zone).toInstant(), Instant.now())
        return TimeRangeFilter.between(start, maxOf(start, end))
    }

    suspend fun day(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): DayView {
        val granted = granted()
        val range = range(date, zone)
        val r = client.aggregate(AggregateRequest(
            setOf(StepsRecord.COUNT_TOTAL, DistanceRecord.DISTANCE_TOTAL, ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL,
                TotalCaloriesBurnedRecord.ENERGY_TOTAL, ExerciseSessionRecord.EXERCISE_DURATION_TOTAL),
            range,
        ))
        // Which apps wrote steps that day, and how many each counted on its own.
        val sources = r.dataOrigins.map { o ->
            val n = client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), range, setOf(DataOrigin(o.packageName))))
            SourceSteps(o.packageName, n[StepsRecord.COUNT_TOTAL] ?: 0)
        }.filter { it.steps > 0 }.sortedByDescending { it.steps }
        val day = DayData(
            date = date,
            steps = r[StepsRecord.COUNT_TOTAL] ?: 0,
            meters = r[DistanceRecord.DISTANCE_TOTAL]?.inMeters,
            activeKcal = r[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.inKilocalories,
            totalKcal = r[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.inKilocalories,
            workoutMinutes = r[ExerciseSessionRecord.EXERCISE_DURATION_TOTAL]?.toMinutes(),
            sources = sources,
        )
        val workouts = client.readRecords(ReadRecordsRequest(ExerciseSessionRecord::class, range, ascendingOrder = false, pageSize = 50))
            .records.map { Workout(it.startTime, it.endTime, it.exerciseType, it.title, it.metadata.dataOrigin.packageName) }
        val t = System.currentTimeMillis()
        val v = vitals(date, granted, zone)
        lastVitalsMs = System.currentTimeMillis() - t
        return DayView(day, workouts, v)
    }

    /** De-duplicated steps per day for the last [days] days, today last. One query. */
    suspend fun history(days: Int, zone: ZoneId = ZoneId.systemDefault()): List<DaySteps> {
        val today = LocalDate.now(zone)
        val first = today.minusDays(days - 1L)
        val groups = client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(
            setOf(StepsRecord.COUNT_TOTAL),
            TimeRangeFilter.between(first.atStartOfDay(), today.plusDays(1).atStartOfDay()),
            Period.ofDays(1),
        ))
        val byDay = groups.associate { it.startTime.toLocalDate() to (it.result[StepsRecord.COUNT_TOTAL] ?: 0L) }
        return (0 until days.toLong()).map { first.plusDays(it) }.map { DaySteps(it, byDay[it] ?: 0) }
    }

    /** What the recording app measured during one workout. */
    suspend fun workoutStats(w: Workout): WorkoutStats {
        val r = client.aggregate(AggregateRequest(
            setOf(StepsRecord.COUNT_TOTAL, DistanceRecord.DISTANCE_TOTAL, ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL,
                TotalCaloriesBurnedRecord.ENERGY_TOTAL),
            TimeRangeFilter.between(w.start, w.end), setOf(DataOrigin(w.pkg)),
        ))
        return WorkoutStats(
            steps = r[StepsRecord.COUNT_TOTAL],
            meters = r[DistanceRecord.DISTANCE_TOTAL]?.inMeters,
            activeKcal = r[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.inKilocalories,
            totalKcal = r[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.inKilocalories,
        )
    }

    /** Today's de-duplicated steps (used by the widget, possibly in the background). */
    suspend fun stepsToday(zone: ZoneId = ZoneId.systemDefault()): Long {
        val r = client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), range(LocalDate.now(zone), zone)))
        return r[StepsRecord.COUNT_TOTAL] ?: 0
    }
}
