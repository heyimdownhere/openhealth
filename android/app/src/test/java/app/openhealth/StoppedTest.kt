package app.openhealth

import app.openhealth.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class StoppedTest {
    private val today = LocalDate.of(2026, 12, 20)
    private fun days(vararg back: Int) = back.map { today.minusDays(it.toLong()) }.toSet()
    private fun daily(from: Int, to: Int) = (to..from).map { today.minusDays(it.toLong()) }.toSet()
    private fun heart(d: Set<LocalDate>) = SourceDays(Kind.HEART, "Samsung Health", d)

    @Test fun `daily data is missed after two whole days`() {
        assertNull(stopped(heart(daily(30, 0)), today))
        assertNull(stopped(heart(daily(30, 1)), today)) // not synced yet today
        assertNull(stopped(heart(daily(30, 2)), today))
        val s = stopped(heart(daily(30, 3)), today)!!
        assertEquals(today.minusDays(3), s.last); assertEquals(1, s.everyDays)
    }

    @Test fun `a source that takes weekends off gets longer`() {
        // Pauses of 3 days have happened before: 4 is not yet a stop, 5 is.
        assertNull(stopped(heart(days(24, 23, 22, 21, 18, 17, 16, 15, 14, 11, 10, 9, 8, 4)), today))
        assertNotNull(stopped(heart(days(25, 24, 23, 22, 19, 18, 17, 16, 13, 12, 11, 10, 9, 5) - days(5)), today))
    }

    @Test fun `no rhythm without enough days`() {
        assertNull(stopped(heart(emptySet()), today)) // never wrote anything: not "stopped"
        assertNull(stopped(heart(days(50, 40, 30, 20)), today))
        assertNull(stopped(heart(daily(26, 20)), today)) // a week of trying an app
    }

    @Test fun `weekly weigh-ins are given weeks`() {
        fun w(vararg b: Int) = SourceDays(Kind.WEIGHT, "Samsung Health", days(*b))
        assertNull(stopped(w(43, 36, 29, 22, 15), today))
        assertNotNull(stopped(w(50, 43, 36, 29, 22), today))
    }

    @Test fun `steps that come only with workouts wait like workouts`() {
        val d = daily(30, 6)
        val pad = listOf(SourceDays(Kind.STEPS, "OpenPad", d), SourceDays(Kind.WORKOUTS, "OpenPad", d))
        assertTrue(findStopped(pad, today).isEmpty())
        assertEquals(listOf(Kind.STEPS), findStopped(listOf(pad[0], SourceDays(Kind.WORKOUTS, "Samsung Health", d)), today).map { it.kind })
        val long = daily(40, 14)
        val both = findStopped(listOf(SourceDays(Kind.STEPS, "OpenPad", long), SourceDays(Kind.WORKOUTS, "OpenPad", long)), today)
        assertEquals(2, both.size); assertTrue(both.all { it.byYou })
    }

    @Test fun `one card per app, dismissing lasts until it stops again`() {
        val all = findStopped(listOf(heart(daily(30, 5)), SourceDays(Kind.SLEEP, "Samsung Health", daily(30, 8)),
            SourceDays(Kind.STEPS, "Google Fit", daily(30, 4))), today)
        val cards = toWarn(all, emptySet())
        assertEquals(listOf("Samsung Health", "Google Fit"), cards.map { it.first })
        assertEquals(listOf(Kind.SLEEP, Kind.HEART), cards[0].second.map { it.kind })
        val gone = cards[0].second.map { it.key }.toSet()
        assertEquals(listOf("Google Fit"), toWarn(all, gone).map { it.first })
        val again = findStopped(listOf(heart(daily(30, 4))), today)
        assertEquals(1, toWarn(again, gone).size)
    }

    @Test fun `old or unreadable dismissals are dropped`() {
        val k = "${today.minusDays(10)}|HEART|Samsung Health"
        assertEquals(setOf(k), keepDismissed(setOf(k, "${today.minusDays(200)}|HEART|x", "junk"), today))
    }

    @Test fun `hidden cards aren't warned about, steps always are`() {
        assertFalse(Kind.SPO2.shownWith(setOf(Card.HEART))); assertFalse(Kind.WEIGHT.shownWith(setOf(Card.WEIGHT)))
        assertTrue(Kind.STEPS.shownWith(Card.entries.toSet())); assertTrue(Kind.entries.all { it.shownWith(emptySet()) })
    }

    @Test fun `every kind is one of the listed Health Connect types`() {
        assertTrue(Kind.entries.all { it.label in HealthRepo.TYPES })
    }

    @Test fun `words`() {
        assertEquals("steps", joinWords(listOf("steps"))); assertEquals("a, b and c", joinWords(listOf("a", "b", "c")))
        assertEquals("nearly every day", rhythmText(1)); assertEquals("about every 7 days", rhythmText(7))
    }
}
