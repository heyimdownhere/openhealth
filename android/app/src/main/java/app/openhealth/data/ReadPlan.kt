// Reading less on each refresh: what to read again and how to merge it with what was read
// before. The year of steps is read once a day and then only its last week; weight and height
// now and then; HRV days that are over are kept and only newer readings are read. Pure, unit tested.
package app.openhealth.data

import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Days of steps a refresh reads again once the whole year has been read today. */
const val RECENT_DAYS = 7

/** How many days of steps to read: the whole [full] span when it wasn't read [today] yet, else the last week. */
fun historyDaysToRead(readOn: LocalDate?, today: LocalDate, full: Int): Int =
    if (readOn == today) minOf(RECENT_DAYS, full) else full

/** The [days] days ending [today], oldest first: [recent] laid over [old]; days in neither count 0. */
fun mergeHistory(old: List<DaySteps>, recent: List<DaySteps>, today: LocalDate, days: Int): List<DaySteps> {
    val by = HashMap<LocalDate, Long>(days * 2)
    old.forEach { by[it.date] = it.steps }
    recent.forEach { by[it.date] = it.steps }
    val first = today.minusDays(days - 1L)
    return (0 until days.toLong()).map { first.plusDays(it) }.map { DaySteps(it, by[it] ?: 0) }
}

/** Days [first] to [last] as runs of 24-hour days (first day, how many); the others are read one by one. */
data class DayRuns(val runs: List<Pair<LocalDate, Int>>, val single: List<LocalDate>)

/** The day the clocks change has 23 or 25 hours, so one query with 24-hour slices can't run across it. */
fun dayRuns(first: LocalDate, last: LocalDate, zone: ZoneId): DayRuns {
    val runs = mutableListOf<Pair<LocalDate, Int>>()
    val single = mutableListOf<LocalDate>()
    var start = first
    var d = first
    while (!d.isAfter(last)) {
        if (Duration.between(d.atStartOfDay(zone), d.plusDays(1).atStartOfDay(zone)).toHours() != 24L) {
            if (d.isAfter(start)) runs += start to ChronoUnit.DAYS.between(start, d).toInt()
            single += d
            start = d.plusDays(1)
        }
        d = d.plusDays(1)
    }
    if (d.isAfter(start)) runs += start to ChronoUnit.DAYS.between(start, d).toInt()
    return DayRuns(runs, single)
}

/** Whether something last read at [lastMs] (null = never) should be read again at [nowMs]. */
fun due(lastMs: Long?, nowMs: Long, maxAgeMs: Long): Boolean =
    lastMs == null || nowMs < lastMs || nowMs - lastMs >= maxAgeMs

/** Weight and height are read again after this long (and after a save or a pull to refresh). */
const val PROFILE_MAX_AGE_MS = 60 * 60_000L

/** HRV daily averages as of the read on [readOn], and the app that wrote the newest reading. */
data class HrvRead(val readOn: LocalDate, val days: List<HrvDay>, val pkg: String?) {
    val hrv: Hrv? get() = if (days.isEmpty() || pkg == null) null else Hrv(days, pkg)
}

/**
 * The first day to read HRV again: the day of the last read (it wasn't over yet) and the day
 * before (a watch can sync late). Null = read the whole window starting [oldest] (no earlier
 * read, it's too old, or the clock went back).
 */
fun hrvReadFrom(last: HrvRead?, today: LocalDate, oldest: LocalDate): LocalDate? {
    if (last == null || last.readOn.isAfter(today)) return null
    return last.readOn.minusDays(1).takeIf { !it.isBefore(oldest) }
}

/** Earlier days before [from] (and not before [oldest]) plus the days just read, oldest first. */
fun mergeHrv(earlier: List<HrvDay>, fresh: List<HrvDay>, from: LocalDate, oldest: LocalDate): List<HrvDay> =
    (earlier.filter { it.date.isBefore(from) && !it.date.isBefore(oldest) } + fresh.filter { !it.date.isBefore(from) })
        .sortedBy { it.date }
