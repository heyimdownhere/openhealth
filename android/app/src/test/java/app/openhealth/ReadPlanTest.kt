package app.openhealth

import app.openhealth.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ReadPlanTest {
    private val today = LocalDate.of(2026, 12, 10)
    private fun d(back: Long) = today.minusDays(back)

    @Test fun `the whole year once a day, then the last week`() {
        assertEquals(366, historyDaysToRead(null, today, 366))
        assertEquals(366, historyDaysToRead(d(1), today, 366))
        assertEquals(7, historyDaysToRead(today, today, 366))
        assertEquals(3, historyDaysToRead(today, today, 3))
    }

    @Test fun `recent days replace older counts, the span ends today`() {
        val old = (0L..9L).map { DaySteps(d(it + 1), 100) } // read yesterday: ends yesterday
        val recent = listOf(DaySteps(d(1), 5000), DaySteps(today, 1200))
        val m = mergeHistory(old, recent, today, 10)
        assertEquals(10, m.size)
        assertEquals(d(9), m.first().date); assertEquals(today, m.last().date)
        assertEquals(1200L, m.last().steps)
        assertEquals(5000L, m[8].steps)
        assertEquals(100L, m[0].steps)
    }

    @Test fun `days missing from both count zero`() {
        val m = mergeHistory(emptyList(), listOf(DaySteps(today, 42)), today, 3)
        assertEquals(listOf(0L, 0L, 42L), m.map { it.steps })
    }

    @Test fun `read again when never read, too old, or the clock went back`() {
        assertTrue(due(null, 1000, 60_000))
        assertFalse(due(1000, 30_000, 60_000))
        assertTrue(due(1000, 61_000, 60_000))
        assertTrue(due(5000, 1000, 60_000))
    }

    @Test fun `hrv reads again from the day before the last read`() {
        val oldest = d(30)
        assertNull(hrvReadFrom(null, today, oldest))
        assertEquals(d(1), hrvReadFrom(HrvRead(today, emptyList(), null), today, oldest))
        assertEquals(d(4), hrvReadFrom(HrvRead(d(3), emptyList(), null), today, oldest))
        assertNull(hrvReadFrom(HrvRead(d(40), emptyList(), null), today, oldest)) // too old: read it all
        assertNull(hrvReadFrom(HrvRead(today.plusDays(1), emptyList(), null), today, oldest)) // clock went back
    }

    @Test fun `hrv keeps finished days and takes the fresh ones from the re-read day`() {
        val earlier = listOf(HrvDay(d(31), 10.0), HrvDay(d(5), 40.0), HrvDay(d(1), 50.0))
        val fresh = listOf(HrvDay(d(1), 55.0), HrvDay(today, 60.0))
        val m = mergeHrv(earlier, fresh, from = d(1), oldest = d(30))
        assertEquals(listOf(HrvDay(d(5), 40.0), HrvDay(d(1), 55.0), HrvDay(today, 60.0)), m)
    }

    @Test fun `no hrv without days or a source`() {
        assertNull(HrvRead(today, emptyList(), "x").hrv)
        assertNull(HrvRead(today, listOf(HrvDay(today, 1.0)), null).hrv)
        assertEquals(1, HrvRead(today, listOf(HrvDay(today, 1.0)), "x").hrv!!.days.size)
    }
}
