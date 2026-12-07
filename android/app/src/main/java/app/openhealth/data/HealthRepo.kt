// Reads from Health Connect only (phase 1): steps, distance, calories and
// workouts written by Samsung Health (phone + Galaxy Watch), OpenPad and others.
// OpenHealth writes nothing, so it can't add a second copy of anything.
package app.openhealth.data

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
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
        val PERMISSIONS: Set<String> = setOf(
            HealthPermission.getReadPermission(StepsRecord::class),
            HealthPermission.getReadPermission(DistanceRecord::class),
            HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
            HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        )
    }

    suspend fun hasAccess(): Boolean = client.permissionController.getGrantedPermissions().containsAll(PERMISSIONS)

    suspend fun load(zone: ZoneId = ZoneId.systemDefault()): Snapshot {
        val day = LocalDate.now(zone)
        return Snapshot(today(day, zone), week(day), workouts(zone))
    }

    private suspend fun today(day: LocalDate, zone: ZoneId): Today {
        val range = TimeRangeFilter.between(day.atStartOfDay(zone).toInstant(), Instant.now())
        val r = client.aggregate(AggregateRequest(
            setOf(StepsRecord.COUNT_TOTAL, DistanceRecord.DISTANCE_TOTAL, TotalCaloriesBurnedRecord.ENERGY_TOTAL,
                ExerciseSessionRecord.EXERCISE_DURATION_TOTAL),
            range,
        ))
        // Which apps wrote steps today, and how many each counted on its own.
        val stepsOnly = client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), range))
        val sources = stepsOnly.dataOrigins.map { o ->
            val n = client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), range, setOf(DataOrigin(o.packageName))))
            SourceSteps(o.packageName, n[StepsRecord.COUNT_TOTAL] ?: 0)
        }.filter { it.steps > 0 }.sortedByDescending { it.steps }
        return Today(
            steps = r[StepsRecord.COUNT_TOTAL] ?: 0,
            meters = r[DistanceRecord.DISTANCE_TOTAL]?.inMeters,
            kcal = r[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.inKilocalories,
            activeMinutes = r[ExerciseSessionRecord.EXERCISE_DURATION_TOTAL]?.toMinutes(),
            sources = sources,
        )
    }

    /** The last 7 days (today last), de-duplicated steps per day. */
    private suspend fun week(day: LocalDate): List<DaySteps> {
        val first = day.minusDays(6)
        val groups = client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(
            setOf(StepsRecord.COUNT_TOTAL),
            TimeRangeFilter.between(first.atStartOfDay(), day.plusDays(1).atStartOfDay()),
            Period.ofDays(1),
        ))
        val byDay = groups.associate { it.startTime.toLocalDate() to (it.result[StepsRecord.COUNT_TOTAL] ?: 0L) }
        return (0..6L).map { first.plusDays(it) }.map { DaySteps(it, byDay[it] ?: 0) }
    }

    /** Workouts from the last 14 days, newest first. */
    private suspend fun workouts(zone: ZoneId): List<Workout> {
        val from = LocalDate.now(zone).minusDays(13).atStartOfDay(zone).toInstant()
        val r = client.readRecords(ReadRecordsRequest(
            ExerciseSessionRecord::class, TimeRangeFilter.between(from, Instant.now()), ascendingOrder = false, pageSize = 50,
        ))
        return r.records.map { Workout(it.startTime, it.endTime, it.exerciseType, it.title, it.metadata.dataOrigin.packageName) }
    }
}
