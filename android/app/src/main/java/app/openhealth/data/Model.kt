// Plain data and pure helpers (unit tested).
package app.openhealth.data

import androidx.health.connect.client.records.ExerciseSessionRecord as E
import androidx.health.connect.client.records.SleepSessionRecord as S
import java.time.Instant
import java.time.LocalDate

const val SAMSUNG_HEALTH = "com.sec.android.app.shealth"

data class SourceSteps(val pkg: String, val steps: Long) {
    val name get() = sourceName(pkg)
}

/**
 * One day's totals. [steps] is after Health Connect removed overlaps: for minutes both the watch
 * and OpenPad counted, only the source higher in its priority list is kept.
 */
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
    val seconds: Long get() = maxOf(0, end.epochSecond - start.epochSecond)
    val minutes: Long get() = seconds / 60
    val name: String get() = title?.takeIf { it.isNotBlank() } ?: exerciseName(type)
    val source: String get() = sourceName(pkg)
}

/** What the app that recorded a workout measured during it. */
data class WorkoutStats(val steps: Long?, val meters: Double?, val activeKcal: Double?, val totalKcal: Double?)

/** Heart rate for one day (from the watch, via Samsung Health). */
data class HeartDay(
    val resting: Long?, val min: Long?, val max: Long?,
    /** Per hour of the day (0–23): lowest and highest bpm, or null when no reading. */
    val hours: List<Pair<Long, Long>?>,
)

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
    val list = listOf("Deep", "Light", "REM", "Asleep", "Awake")
        .mapNotNull { n -> by[n]?.takeIf { it > 0 }?.let { StageMinutes(n, it) } }
    return list.filter { it.name != "Awake" }.sumOf { it.minutes } to list
}

/** Watch data for a day; each part is null when there's none (or no permission). */
data class Vitals(val heart: HeartDay? = null, val sleep: Sleep? = null, val spo2: Double? = null)

/** One page of the day view. */
data class DayView(val day: DayData, val workouts: List<Workout>, val vitals: Vitals, val intake: Intake?)

/** Days of [month] laid out Monday-first, with nulls before the 1st. */
fun monthGrid(month: java.time.YearMonth): List<LocalDate?> =
    List(month.atDay(1).dayOfWeek.value - 1) { null } + daysFrom(month.atDay(1), month.lengthOfMonth())

/** [n] days in a row, starting with [first]. */
fun daysFrom(first: LocalDate, n: Int): List<LocalDate> = (0 until n.toLong()).map { first.plusDays(it) }

/** CSV of daily steps, oldest first. */
fun stepsCsv(history: List<DaySteps>): String =
    "date,steps\n" + history.sortedBy { it.date }.joinToString("") { "${it.date},${it.steps}\n" }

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

private const val M_PER_MILE = 1609.344

/** Metres in the shown unit. */
private fun distance(meters: Double, miles: Boolean): Double = meters / if (miles) M_PER_MILE else 1000.0

/** Step length when no height is saved: about that of someone 1.75 m tall. */
private const val DEFAULT_STEP_M = 0.725

/**
 * Roughly how far [steps] are, in metres: a walking step is about 0.414 of your height. Worked out
 * rather than read, because a phone's own steps come without a distance.
 */
fun stepsMeters(steps: Long, heightM: Double?): Double =
    steps * (heightM?.takeIf { it in 1.0..2.5 }?.times(0.414) ?: DEFAULT_STEP_M)

/** "≈ 0.9 mi", "≈ 104 mi": one decimal below 100. */
fun fmtStepsDistance(steps: Long, heightM: Double?, miles: Boolean): String {
    val v = distance(stepsMeters(steps, heightM), miles)
    return "≈ " + (if (v < 99.95) "%.1f".format(v) else fmtInt(Math.round(v))) + if (miles) " mi" else " km"
}

/** Average pace as "m:ss", per mile or per km, or null when there's no distance. */
fun fmtPace(seconds: Long, meters: Double?, miles: Boolean): String? {
    if (meters == null || meters < 10 || seconds <= 0) return null
    val per = seconds / distance(meters, miles)
    if (per > 99 * 60) return null
    val s = Math.round(per)
    return "%d:%02d".format(s / 60, s % 60)
}

fun fmtAgo(seconds: Long): String = when {
    seconds < 60 -> "just now"
    seconds < 3600 -> "${seconds / 60} min ago"
    else -> "${seconds / 3600} h ago"
}

fun overlap(total: Long, sources: List<SourceSteps>): Long = maxOf(0, sources.sumOf { it.steps } - total)

/**
 * A source whose own count is clearly above the day's total, so Health Connect left most of
 * it out: for minutes two apps both recorded, it keeps only the app higher in its priority
 * list, even when that app counted fewer steps (a phone lying still during a treadmill walk).
 * Returns the source and how many of its steps were left out at least.
 */
fun leftOut(total: Long, sources: List<SourceSteps>): Pair<SourceSteps, Long>? =
    sources.filter { it.steps - total >= maxOf(500, it.steps / 5) }.maxByOrNull { it.steps }?.let { it to it.steps - total }

/** Friendly names for the apps we expect; anything else shows its package. */
fun sourceName(pkg: String): String = when {
    pkg == SAMSUNG_HEALTH -> "Samsung Health"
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

// NumberFormat is slow to create and not thread-safe: one per thread, made again if the locale changes.
private val intFormat = ThreadLocal<Pair<java.util.Locale, java.text.NumberFormat>>()

fun fmtInt(n: Long): String {
    val locale = java.util.Locale.getDefault(java.util.Locale.Category.FORMAT)
    val f = intFormat.get()?.takeIf { it.first == locale }
        ?: (locale to java.text.NumberFormat.getIntegerInstance(locale)).also { intFormat.set(it) }
    return f.second.format(n)
}

fun distanceUnit(miles: Boolean): String = if (miles) "mi" else "km"
fun weightUnit(pounds: Boolean): String = if (pounds) "lb" else "kg"
fun fmtKcal(kcal: Double): String = "${fmtInt(Math.round(kcal))} kcal"

fun fmtDistance(meters: Double?, miles: Boolean): String =
    if (meters == null) "–" else "%.2f".format(distance(meters, miles))

fun fmtMinutes(min: Long?): String = when {
    min == null -> "–"
    min >= 60 -> "${min / 60}h ${min % 60}m"
    else -> "${min}m"
}

data class WeightPoint(val at: Instant, val kg: Double)

/** Weight and body fat as Samsung Health (or a scale app) shared them; latest first in [series]. */
data class Body(
    val series: List<WeightPoint>,
    val pkg: String,
    val fatPercent: Double?,
) {
    val latest: WeightPoint get() = series.first()
    val source: String get() = sourceName(pkg)
}

const val KG_PER_LB = 0.45359237

fun fmtWeight(kg: Double, pounds: Boolean): String = "%.1f".format(if (pounds) kg / KG_PER_LB else kg)

/**
 * Change from the reading closest to [days] days before the latest one (at least half that
 * long ago, so two readings an hour apart aren't called a trend). Null without such a reading.
 */
fun weightChange(series: List<WeightPoint>, days: Long = 30): Double? {
    val latest = series.maxByOrNull { it.at } ?: return null
    val target = latest.at.minusSeconds(days * 86400)
    val old = series.filter { it.at.isBefore(latest.at.minusSeconds(days * 86400 / 2)) }
        .minByOrNull { Math.abs(it.at.epochSecond - target.epochSecond) } ?: return null
    return latest.kg - old.kg
}

/** "+1.2 lb", "−0.4 kg", "no change". */
fun fmtWeightChange(deltaKg: Double, pounds: Boolean): String {
    val v = if (pounds) deltaKg / KG_PER_LB else deltaKg
    if (Math.abs(v) < 0.05) return "no change"
    return (if (v > 0) "+" else "−") + "%.1f".format(Math.abs(v)) + if (pounds) " lb" else " kg"
}

/** "just now", "5 min ago", "3 h ago", "yesterday", "4 days ago". */
fun fmtAgoLong(seconds: Long): String = when {
    seconds < 86400 -> fmtAgo(seconds)
    seconds < 2 * 86400 -> "yesterday"
    else -> "${seconds / 86400} days ago"
}

/**
 * What Health Connect holds for one data type: the newest record in the last 30 days and who
 * wrote it, and Samsung Health's own newest record (it may be older than another app's).
 */
data class TypeStatus(val name: String, val allowed: Boolean, val newest: Instant?, val pkg: String?, val samsung: Instant? = null) {
    val source: String? get() = pkg?.let { sourceName(it) }
    /** Another app wrote the newest record: worth saying whether Samsung Health wrote any. */
    val otherNewest: Boolean get() = pkg != null && pkg != SAMSUNG_HEALTH
}

/** Latest height (metres) and the app that saved it. */
data class Height(val meters: Double, val pkg: String) {
    val source: String get() = sourceName(pkg)
}

const val M_PER_IN = 0.0254
val HEIGHT_CM = 100.0..250.0
val WEIGHT_KG = 25.0..350.0

/** A number as typed, with a decimal point or comma. */
fun parseNumber(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()

/** "5 ft 10 in" or "178 cm". */
fun fmtHeight(m: Double, imperial: Boolean): String {
    if (!imperial) return "${Math.round(m * 100)} cm"
    val inches = Math.round(m / M_PER_IN).toInt()
    return "${inches / 12} ft ${inches % 12} in"
}

/** Feet + inches → metres, or null when blank, unreadable or outside [HEIGHT_CM]. */
fun parseHeightImperial(ft: String, inch: String): Double? {
    val f = ft.trim().ifEmpty { "0" }.toIntOrNull() ?: return null
    val i = parseNumber(inch.ifBlank { "0" }) ?: return null
    if (f == 0 && i == 0.0 || i < 0 || i >= 12 || f < 0) return null
    return ((f * 12 + i) * M_PER_IN).takeIf { it * 100 in HEIGHT_CM }
}

fun parseHeightCm(cm: String): Double? =
    parseNumber(cm)?.takeIf { it in HEIGHT_CM }?.let { it / 100 }

/** Pounds or kilograms → kilograms, or null when unreadable or outside [WEIGHT_KG]. */
fun parseWeight(s: String, pounds: Boolean): Double? =
    parseNumber(s)?.let { if (pounds) it * KG_PER_LB else it }?.takeIf { it in WEIGHT_KG }

fun bmi(kg: Double, m: Double): Double = kg / (m * m)

/** WHO adult BMI ranges. */
fun bmiRange(b: Double): String = when {
    b < 18.5 -> "below the healthy range"
    b < 25 -> "healthy range"
    b < 30 -> "above the healthy range"
    else -> "well above the healthy range"
}
