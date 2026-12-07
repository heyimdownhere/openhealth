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
        if (feature(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY)) add(HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY)
        if (feature(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND)) add(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND)
    }

    suspend fun hasAccess(): Boolean = client.permissionController.getGrantedPermissions().containsAll(CORE)

    private fun range(date: LocalDate, zone: ZoneId): TimeRangeFilter {
        val start = date.atStartOfDay(zone).toInstant()
        val end = minOf(date.plusDays(1).atStartOfDay(zone).toInstant(), Instant.now())
        return TimeRangeFilter.between(start, maxOf(start, end))
    }

    suspend fun day(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): DayView {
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
        return DayView(day, workouts)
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
