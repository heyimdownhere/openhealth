// Plain data and pure helpers (unit tested). Health Connect itself removes
// overlaps between sources: when the watch (via Samsung Health) and OpenPad
// both counted the same minutes, only the higher-priority source is kept.
package app.openhealth.data

import androidx.health.connect.client.records.ExerciseSessionRecord as E
import androidx.health.connect.client.records.SleepSessionRecord as S
import java.time.Instant
import java.time.LocalDate

data class SourceSteps(val pkg: String, val steps: Long) {
    val name get() = sourceName(pkg)
}

/** One day's totals. Steps are after Health Connect's de-duplication: the number to trust. */
data class DayData(
    val date: LocalDate,
    val steps: Long,
    val meters: Double?,
    val activeKcal: Double?,
    val totalKcal: Double?,
    val workoutMinutes: Long?,
    /** Each app's own count, before de-duplication. */
    val sources: List<SourceSteps>,
) {
    /** Steps counted by more than one source and therefore left out of [steps]. */
    val overlap: Long get() = overlap(steps, sources)
}

data class DaySteps(val date: LocalDate, val steps: Long)

data class Workout(val start: Instant, val end: Instant, val type: Int, val title: String?, val pkg: String) {
    val minutes: Long get() = maxOf(0, (end.epochSecond - start.epochSecond) / 60)
    val seconds: Long get() = maxOf(0, end.epochSecond - start.epochSecond)
    val name: String get() = title?.takeIf { it.isNotBlank() } ?: exerciseName(type)
    val source: String get() = sourceName(pkg)
}

/** Totals recorded during one workout by the app that recorded it. */
data class WorkoutStats(val steps: Long?, val meters: Double?, val activeKcal: Double?, val totalKcal: Double?)

/** Heart rate for one day (from the watch, via Samsung Health). */
data class HeartDay(
    val resting: Long?, val min: Long?, val max: Long?, val avg: Long?,
    /** Per hour of the day (0–23): lowest and highest bpm, or null when no reading. */
    val hours: List<Pair<Long, Long>?>,
)

/** Minutes of one sleep stage group. */
data class StageMinutes(val name: String, val minutes: Long)

/** The night that ended on the shown day. */
data class Sleep(val start: Instant, val end: Instant, val asleepMinutes: Long, val stages: List<StageMinutes>, val pkg: String) {
    val source: String get() = sourceName(pkg)
}

/** Raw sleep stage: Health Connect stage type and its span in seconds. */
data class StageSpan(val type: Int, val seconds: Long)

/**
 * Groups raw stages into Awake / REM / Light / Deep (plus "Asleep" for watches that
 * only say "sleeping"). Asleep time leaves out awake and out-of-bed stages; with no
 * stages it's the whole session.
 */
fun sleepSummary(sessionSeconds: Long, stages: List<StageSpan>): Pair<Long, List<StageMinutes>> {
    if (stages.isEmpty()) return sessionSeconds / 60 to emptyList()
    fun group(t: Int) = when (t) {
        S.STAGE_TYPE_AWAKE, S.STAGE_TYPE_AWAKE_IN_BED, S.STAGE_TYPE_OUT_OF_BED -> "Awake"
        S.STAGE_TYPE_REM -> "REM"
        S.STAGE_TYPE_LIGHT -> "Light"
        S.STAGE_TYPE_DEEP -> "Deep"
        else -> "Asleep"
    }
    val by = stages.groupBy { group(it.type) }.mapValues { (_, l) -> l.sumOf { it.seconds } / 60 }
    val order = listOf("Deep", "Light", "REM", "Asleep", "Awake")
    val list = order.mapNotNull { n -> by[n]?.takeIf { it > 0 }?.let { StageMinutes(n, it) } }
    return list.filter { it.name != "Awake" }.sumOf { it.minutes } to list
}

/** Watch data for a day; each part is null when there's none (or no permission). */
data class Vitals(val heart: HeartDay?, val sleep: Sleep?, val spo2: Double?)

/** One page of the day view. */
data class DayView(val day: DayData, val workouts: List<Workout>, val vitals: Vitals = Vitals(null, null, null))

/** Days of [month] laid out Monday-first, with nulls before the 1st. */
fun monthGrid(month: java.time.YearMonth): List<LocalDate?> {
    val first = month.atDay(1)
    val lead = first.dayOfWeek.value - 1
    return List(lead) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
}

/** CSV of daily steps, oldest first. */
fun stepsCsv(history: List<DaySteps>): String =
    "date,steps\n" + history.sortedBy { it.date }.joinToString("") { "${it.date},${it.steps}\n" }

/** The 7 days ending on [end] (fewer if history doesn't reach back that far). */
fun weekEnding(history: List<DaySteps>, end: LocalDate): List<DaySteps> =
    history.filter { !it.date.isAfter(end) && it.date.isAfter(end.minusDays(7)) }.sortedBy { it.date }

/**
 * Days in a row at goal, counting back from today. Today counts once it's
 * reached; until then the streak runs to yesterday, so it doesn't reset each morning.
 */
fun streak(history: List<DaySteps>, goal: Int, today: LocalDate): Int {
    val by = history.associate { it.date to it.steps }
    var d = if ((by[today] ?: 0) >= goal) today else today.minusDays(1)
    var n = 0
    while ((by[d] ?: 0) >= goal) { n++; d = d.minusDays(1) }
    return n
}

/** Average steps over the completed days of [week] (today is left out: it isn't over). */
fun average(week: List<DaySteps>, today: LocalDate): Long? =
    week.filter { it.date.isBefore(today) }.takeIf { it.isNotEmpty() }?.let { l -> l.sumOf { it.steps } / l.size }

/** Average pace as "m:ss", per mile or per km, or null when there's no distance. */
fun fmtPace(seconds: Long, meters: Double?, miles: Boolean): String? {
    if (meters == null || meters < 10 || seconds <= 0) return null
    val per = seconds / (if (miles) meters / 1609.344 else meters / 1000.0)
    if (per > 99 * 60) return null
    val s = Math.round(per)
    return "%d:%02d".format(s / 60, s % 60)
}

/** "just now", "5 min ago", "2 h ago". */
fun fmtAgo(seconds: Long): String = when {
    seconds < 60 -> "just now"
    seconds < 3600 -> "${seconds / 60} min ago"
    else -> "${seconds / 3600} h ago"
}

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
