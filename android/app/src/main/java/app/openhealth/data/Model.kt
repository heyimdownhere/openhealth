// Plain data and pure helpers (unit tested). Health Connect itself removes
// overlaps between sources: when the watch (via Samsung Health) and OpenPad
// both counted the same minutes, only the higher-priority source is kept.
package app.openhealth.data

import androidx.health.connect.client.records.ExerciseSessionRecord as E
import java.time.Instant
import java.time.LocalDate

data class SourceSteps(val pkg: String, val steps: Long) {
    val name get() = sourceName(pkg)
}

data class Today(
    /** Steps after Health Connect's de-duplication: the number to trust. */
    val steps: Long,
    val meters: Double?,
    val kcal: Double?,
    val activeMinutes: Long?,
    /** Each app's own count, before de-duplication. */
    val sources: List<SourceSteps>,
) {
    /** Steps counted by more than one source and therefore left out of [steps]. */
    val overlap: Long get() = overlap(steps, sources)
}

data class DaySteps(val date: LocalDate, val steps: Long)

data class Workout(val start: Instant, val end: Instant, val type: Int, val title: String?, val pkg: String) {
    val minutes: Long get() = maxOf(0, (end.epochSecond - start.epochSecond) / 60)
    val name: String get() = title?.takeIf { it.isNotBlank() } ?: exerciseName(type)
    val source: String get() = sourceName(pkg)
}

data class Snapshot(val today: Today, val week: List<DaySteps>, val workouts: List<Workout>)

fun overlap(total: Long, sources: List<SourceSteps>): Long = maxOf(0, sources.sumOf { it.steps } - total)

/** Friendly names for the apps we expect; anything else shows its package. */
fun sourceName(pkg: String): String = when {
    pkg == "com.sec.android.app.shealth" -> "Samsung Health"
    // Android 16+: Health Connect's own step tracking from the phone's sensors.
    // The package carries a per-device id (com.android.healthconnect.phone.<id>).
    pkg.startsWith("com.android.healthconnect.phone") -> "This phone"
    pkg.startsWith("com.android.healthconnect") || pkg.startsWith("com.google.android.healthconnect") -> "Health Connect"
    pkg.startsWith("app.openpad") -> "OpenPad"
    pkg.startsWith("com.alltrails") -> "AllTrails"
    pkg == "com.google.android.apps.fitness" -> "Google Fit"
    pkg.startsWith("app.openhealth") -> "OpenHealth"
    else -> pkg
}

/** Names for the common Health Connect exercise types. */
fun exerciseName(type: Int): String = when (type) {
    E.EXERCISE_TYPE_WALKING -> "Walk"; E.EXERCISE_TYPE_RUNNING -> "Run"; E.EXERCISE_TYPE_RUNNING_TREADMILL -> "Treadmill run"
    E.EXERCISE_TYPE_HIKING -> "Hike"; E.EXERCISE_TYPE_BIKING -> "Bike"; E.EXERCISE_TYPE_BIKING_STATIONARY -> "Indoor bike"
    E.EXERCISE_TYPE_SWIMMING_POOL -> "Swim (pool)"; E.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "Swim (open water)"
    E.EXERCISE_TYPE_STRENGTH_TRAINING -> "Strength"; E.EXERCISE_TYPE_WEIGHTLIFTING -> "Weights"; E.EXERCISE_TYPE_YOGA -> "Yoga"
    E.EXERCISE_TYPE_ELLIPTICAL -> "Elliptical"; E.EXERCISE_TYPE_ROWING_MACHINE -> "Rowing machine"
    E.EXERCISE_TYPE_STAIR_CLIMBING -> "Stairs"; E.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "HIIT"
    else -> "Workout"
}

fun fmtInt(n: Long): String = java.text.NumberFormat.getIntegerInstance().format(n)

fun fmtDistance(meters: Double?, miles: Boolean): String =
    if (meters == null) "–" else "%.2f".format(if (miles) meters / 1609.344 else meters / 1000.0)

fun fmtMinutes(min: Long?): String = when {
    min == null -> "–"
    min >= 60 -> "${min / 60}h ${min % 60}m"
    else -> "${min}m"
}
