package app.openhealth

import app.openhealth.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

class WeekReportTest {
    init { Locale.setDefault(Locale.US) }
    private val zone = ZoneId.of("America/Chicago")
    private val thu = LocalDate.of(2026, 12, 10) // a Thursday
    private val mon = LocalDate.of(2026, 12, 7)
    private fun at(d: LocalDate, h: Int, m: Int = 0) = LocalDateTime.of(d.year, d.month, d.dayOfMonth, h, m).atZone(zone).toInstant()
    private fun rows(w: WeekSpan, steps: List<DaySteps> = emptyList(), reads: WeekReads? = null, kg: List<WeightPoint> = emptyList()) =
        weekRows(w, steps, reads, kg, false, zone)

    @Test fun `a week in progress is its finished days against the same weekdays`() {
        val w = weekSpan(mon, thu)
        assertEquals(listOf(mon, mon.plusDays(1), mon.plusDays(2)), w.days)
        assertEquals(w.days.map { it.minusDays(7) }, w.before)
        assertTrue(weekSpan(mon, mon).days.isEmpty())
        assertEquals(6, weekSpan(mon, mon.plusDays(6)).days.size)
    }

    @Test fun `a week that is over is a whole one`() {
        (0L..6L).forEach { assertEquals(mon, mondayOf(mon.plusDays(it))) }
        val w = weekSpan(mon.minusDays(7), thu)
        assertEquals(mon.minusDays(7), w.days.first()); assertEquals(mon.minusDays(1), w.days.last())
        assertEquals(mon.minusDays(14), w.before.first()); assertEquals(7, w.before.size)
    }

    @Test fun `a month in progress is compared with the same dates, a whole one with the whole month before`() {
        val dec = YearMonth.of(2026, 12)
        val now = monthSpan(dec, thu)
        assertEquals((1..9).map { dec.atDay(it) }, now.days)
        assertEquals((1..9).map { dec.minusMonths(1).atDay(it) }, now.before)
        val nov = monthSpan(dec.minusMonths(1), thu)
        assertEquals(30, nov.days.size); assertEquals(31, nov.before.size)
        assertTrue(monthSpan(dec, dec.atDay(1)).days.isEmpty())
        // March 30: February has no 29th to compare with.
        assertEquals(28, monthSpan(YearMonth.of(2027, 3), LocalDate.of(2027, 3, 30)).before.size)
    }

    @Test fun `gaps in months of different length are counted per month`() {
        val nov = monthSpan(YearMonth.of(2026, 11), thu)
        val r = rows(nov, listOf(DaySteps(nov.days[0], 5000), DaySteps(nov.before[0], 4000))).single()
        assertEquals("Data for 1 of 30 days, 1 of 31 before", r.coverage)
    }

    @Test fun `today and the later days of last week don't count`() {
        val steps = listOf(DaySteps(thu, 90_000), DaySteps(thu.minusDays(7), 90_000)) +
            (0L..2L).flatMap { listOf(DaySteps(mon.plusDays(it), 8000), DaySteps(mon.plusDays(it - 7), 7000)) }
        assertEquals(listOf(WeekRow("Steps a day", "8,000", "7,000", "+1,000")), rows(weekSpan(mon, thu), steps))
    }

    @Test fun `days without data are left out of the average, not counted as zero`() {
        val steps = listOf(DaySteps(mon, 6000), DaySteps(mon.plusDays(1), 0), DaySteps(mon.minusDays(7), 6000),
            DaySteps(mon.minusDays(6), 6000), DaySteps(mon.minusDays(5), 6000))
        val r = rows(weekSpan(mon, thu), steps).single()
        assertEquals("6,000", r.now); assertEquals("same", r.change); assertEquals("Data for 1 of 3 days", r.coverage)
    }

    @Test fun `a week with no data shows no change`() {
        val old = rows(weekSpan(mon, thu), listOf(DaySteps(mon.minusDays(7), 6000))).single()
        assertNull(old.now); assertNull(old.change); assertEquals("6,000", old.before)
        val new = rows(weekSpan(mon, thu), listOf(DaySteps(mon, 6000))).single()
        assertNull(new.before); assertNull(new.change)
        assertTrue(rows(weekSpan(mon, thu), listOf(DaySteps(mon, 0)), WeekReads(emptyList(), emptyMap())).isEmpty())
    }

    @Test fun `a walk recorded by two apps counts once`() {
        val a = WalkSpan(at(mon, 9), at(mon, 9, 30)); val b = WalkSpan(at(mon, 9, 5), at(mon, 9, 40))
        val c = WalkSpan(at(mon, 18), at(mon, 18, 20)); val old = WalkSpan(at(mon.minusDays(7), 9), at(mon.minusDays(7), 10, 30))
        val r = rows(weekSpan(mon, thu), reads = WeekReads(listOf(c, b, a, old), null)).single()
        assertEquals(WeekRow("Walks", "2 · 1h 0m", "1 · 1h 30m", "−30m", none = "None recorded"), r)
        // Back to back walks stay two; a broken record is dropped.
        assertEquals(2, mergeWalks(listOf(WalkSpan(at(mon, 9), at(mon, 10)), WalkSpan(at(mon, 10), at(mon, 11)), WalkSpan(at(mon, 12), at(mon, 12)))).size)
    }

    @Test fun `a night belongs to the day it ended, naps don't replace it`() {
        val n = nights(listOf(SleepSpan(at(mon.minusDays(1), 23), at(mon, 7), 450), SleepSpan(at(mon, 14), at(mon, 15), 55)), zone)
        assertEquals(mapOf(mon to 450L), n)
        val r = rows(weekSpan(mon, thu), reads = WeekReads(null, n + (mon.minusDays(7) to 420L))).single()
        assertEquals("7h 30m", r.now); assertEquals("+30m", r.change); assertEquals("Data for 1 of 3 nights, 1 of 3 before", r.coverage)
    }

    @Test fun `weight averages days, not readings`() {
        val kg = listOf(WeightPoint(at(mon, 7), 80.0), WeightPoint(at(mon, 8), 80.0), WeightPoint(at(mon.plusDays(1), 7), 81.0),
            WeightPoint(at(mon.minusDays(7), 7), 81.0))
        val r = rows(weekSpan(mon, thu), kg = kg).single()
        assertEquals("80.5 kg", r.now); assertEquals("81.0 kg", r.before); assertEquals("−0.5 kg", r.change)
    }

    @Test fun `a year is read in runs of 24-hour days, clock changes on their own`() {
        val first = LocalDate.of(2025, 12, 22); val last = LocalDate.of(2026, 12, 22)
        val p = dayRuns(first, last, zone)
        assertEquals(listOf(LocalDate.of(2026, 3, 8), LocalDate.of(2026, 11, 1)), p.single)
        val all = p.runs.flatMap { (d, n) -> (0 until n).map { d.plusDays(it.toLong()) } } + p.single
        assertEquals((0L..365L).map { first.plusDays(it) }, all.sorted())
        assertEquals(DayRuns(listOf(mon to 3), emptyList()), dayRuns(mon, thu.minusDays(1), zone))
        assertEquals(DayRuns(emptyList(), listOf(LocalDate.of(2026, 3, 8))), dayRuns(LocalDate.of(2026, 3, 8), LocalDate.of(2026, 3, 8), zone))
    }
}
