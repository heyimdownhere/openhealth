// A week or month against the one before: steps, walks, sleep and weight. Pure, unit tested.
// Fair by design: only finished days count, a week (or month) in progress is compared with
// the same days of the one before, averages are per day that has data, and missing data stays
// missing (never a zero, never a drop).
package app.openhealth.data

import androidx.health.connect.client.records.ExerciseSessionRecord as E
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** The finished days of a week or month (oldest first) and the days they are compared with. */
data class WeekSpan(val days: List<LocalDate>, val before: List<LocalDate>)

fun mondayOf(d: LocalDate): LocalDate = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

/** The week from [monday] without [today] or later (not over yet), against the same weekdays a week earlier. */
fun weekSpan(monday: LocalDate, today: LocalDate): WeekSpan {
    val days = daysFrom(monday, 7).filter { it.isBefore(today) }
    return WeekSpan(days, days.map { it.minusDays(7) })
}

/**
 * [month] without [today] or later. A whole month is compared with the whole month before; one in
 * progress with the same dates of the month before (as far as that month has them).
 */
fun monthSpan(month: YearMonth, today: LocalDate): WeekSpan {
    val days = daysFrom(month.atDay(1), month.lengthOfMonth()).filter { it.isBefore(today) }
    val prev = month.minusMonths(1)
    val n = if (days.size == month.lengthOfMonth()) prev.lengthOfMonth() else minOf(days.size, prev.lengthOfMonth())
    return WeekSpan(days, daysFrom(prev.atDay(1), n))
}

data class WalkSpan(val start: Instant, val end: Instant)

fun isWalk(type: Int): Boolean = type == E.EXERCISE_TYPE_WALKING || type == E.EXERCISE_TYPE_HIKING

/** Walks that overlap (two apps recorded the same one) become one, oldest first. */
fun mergeWalks(walks: List<WalkSpan>): List<WalkSpan> {
    val out = mutableListOf<WalkSpan>()
    walks.filter { it.end.isAfter(it.start) }.sortedBy { it.start }.forEach { w ->
        val last = out.lastOrNull()
        if (last != null && w.start.isBefore(last.end)) out[out.size - 1] = last.copy(end = maxOf(last.end, w.end))
        else out += w
    }
    return out
}

data class SleepSpan(val start: Instant, val end: Instant, val asleepMinutes: Long)

/** Minutes asleep per night, by the day it ended; the longest session of a day, like the Sleep card. */
fun nights(sessions: List<SleepSpan>, zone: ZoneId): Map<LocalDate, Long> =
    sessions.groupBy { it.end.atZone(zone).toLocalDate() }
        .mapValues { (_, l) -> l.maxBy { it.end.epochSecond - it.start.epochSecond }.asleepMinutes }

/** What the report needs beyond the steps and weight the app already has; null = not allowed or not read. */
data class WeekReads(val walks: List<WalkSpan>?, val nights: Map<LocalDate, Long>?)

/** One line of the comparison, ready to show. [now] or [before] is null when there's no data for it. */
data class WeekRow(
    val label: String,
    val now: String?,
    val before: String?,
    /** The difference, only when both weeks have data. */
    val change: String?,
    /** What to say when [now] is null. */
    val none: String = "No data",
    /** How many days the averages rest on, when some are missing. */
    val coverage: String? = null,
)

private fun signed(diff: Long, fmt: (Long) -> String): String = when {
    diff > 0 -> "+" + fmt(diff)
    diff < 0 -> "−" + fmt(-diff)
    else -> "same"
}

private fun coverage(now: Int, before: Int, of: Int, ofBefore: Int, unit: String): String? = when {
    now in 1 until of && before in 1 until ofBefore -> "Data for $now of $of $unit, $before of $ofBefore before"
    now in 1 until of -> "Data for $now of $of $unit"
    before in 1 until ofBefore -> "Data for $before of $ofBefore $unit before"
    else -> null
}

/** A row comparing [now] with [before] (null = no data), or null when both are missing. */
private fun <T : Any> row(label: String, now: T?, before: T?, text: (T) -> String, change: (T, T) -> String,
    none: String = "No data", coverage: String? = null): WeekRow? =
    if (now == null && before == null) null
    else WeekRow(label, now?.let(text), before?.let(text), if (now != null && before != null) change(now, before) else null, none, coverage)

private fun List<Number>.mean(): Double? = if (isEmpty()) null else sumOf { it.toDouble() } / size

/** The rows with something to show; a row empty in both weeks is left out. */
fun weekRows(w: WeekSpan, history: List<DaySteps>, reads: WeekReads?, weights: List<WeightPoint>, pounds: Boolean, zone: ZoneId): List<WeekRow> {
    fun averages(byDay: Map<LocalDate, Long>, label: String, unit: String, fmt: (Long) -> String): WeekRow? {
        val now = w.days.mapNotNull { byDay[it] }
        val before = w.before.mapNotNull { byDay[it] }
        return row(label, now.mean()?.let(Math::round), before.mean()?.let(Math::round), fmt, { a, b -> signed(a - b, fmt) },
            coverage = coverage(now.size, before.size, w.days.size, w.before.size, unit))
    }
    // A day without steps in Health Connect reads as 0: nothing recorded, not a day in bed.
    val steps = averages(history.filter { it.steps > 0 }.associate { it.date to it.steps }, "Steps a day", "days", ::fmtInt)
    val sleep = reads?.nights?.let { averages(it, "Sleep a night", "nights", ::fmtMinutes) }
    val walks = reads?.walks?.let { all ->
        val by = mergeWalks(all).groupBy { it.start.atZone(zone).toLocalDate() }
        fun during(days: List<LocalDate>) = days.flatMap { by[it].orEmpty() }.ifEmpty { null }
        fun minutes(l: List<WalkSpan>) = l.sumOf { it.end.epochSecond - it.start.epochSecond } / 60
        row("Walks", during(w.days), during(w.before), { "${it.size} · ${fmtMinutes(minutes(it))}" },
            { a, b -> signed(minutes(a) - minutes(b), ::fmtMinutes) }, none = "None recorded")
    }
    // Several readings on one day count as one, so a day of weighing often doesn't outweigh the rest.
    val kg = weights.groupBy { it.at.atZone(zone).toLocalDate() }.mapValues { (_, l) -> l.map { it.kg }.average() }
    val weight = row("Average weight", w.days.mapNotNull { kg[it] }.mean(), w.before.mapNotNull { kg[it] }.mean(),
        { fmtWeight(it, pounds) + if (pounds) " lb" else " kg" }, { a, b -> fmtWeightChange(a - b, pounds) })
    return listOfNotNull(steps, walks, sleep, weight)
}
