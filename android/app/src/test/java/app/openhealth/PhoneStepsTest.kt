package app.openhealth

import app.openhealth.data.CounterState
import app.openhealth.data.StepSpan
import app.openhealth.data.countSteps
import app.openhealth.data.splitAtMidnight
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class PhoneStepsTest {
    private val min = 60_000L
    private val t0 = 1_800_000_000_000L

    @Test fun `first reading is only the starting point`() {
        val t = countSteps(null, 3, 12_000, t0, t0 - 3_600_000)
        assertNull(t.span)
        assertEquals(CounterState(3, 12_000, t0), t.next)
    }

    @Test fun `same boot counts the difference`() {
        val t = countSteps(CounterState(3, 12_000, t0), 3, 13_200, t0 + 15 * min, 0)
        assertEquals(StepSpan(t0, t0 + 15 * min, 1_200), t.span)
        assertEquals(CounterState(3, 13_200, t0 + 15 * min), t.next)
    }

    @Test fun `no steps saves nothing but moves on`() {
        val t = countSteps(CounterState(3, 12_000, t0), 3, 12_000, t0 + 15 * min, 0)
        assertNull(t.span)
        assertEquals(t0 + 15 * min, t.next.at)
    }

    @Test fun `after a restart the counter starts from 0, counted from the restart`() {
        val bootAt = t0 + 20 * min
        val t = countSteps(CounterState(3, 12_000, t0), 4, 500, t0 + 30 * min, bootAt)
        assertEquals(StepSpan(bootAt, t0 + 30 * min, 500), t.span)
        assertEquals(CounterState(4, 500, t0 + 30 * min), t.next)
    }

    @Test fun `a lower counter means a restart even without a boot number`() {
        val t = countSteps(CounterState(-1, 12_000, t0), -1, 300, t0 + 15 * min, t0 + 10 * min)
        assertEquals(StepSpan(t0 + 10 * min, t0 + 15 * min, 300), t.span)
    }

    @Test fun `a restart with more steps than before is still caught by the boot number`() {
        val t = countSteps(CounterState(3, 100, t0), 4, 900, t0 + 15 * min, t0 + 5 * min)
        assertEquals(StepSpan(t0 + 5 * min, t0 + 15 * min, 900), t.span)
    }

    @Test fun `restart time before the last reading uses the last reading`() {
        val t = countSteps(CounterState(3, 12_000, t0), 4, 200, t0 + 15 * min, t0 - 60 * min)
        assertEquals(t0, t.span!!.from)
    }

    @Test fun `the clock going back starts again`() {
        val t = countSteps(CounterState(3, 12_000, t0), 3, 12_500, t0 - min, 0)
        assertNull(t.span)
        assertEquals(CounterState(3, 12_500, t0 - min), t.next)
    }

    @Test fun `an impossible jump is dropped`() {
        val t = countSteps(CounterState(3, 0, t0), 3, 50_000, t0 + 15 * min, 0)
        assertNull(t.span)
        assertEquals(50_000L, t.next.counter)
        // A long sleep with a real walk in it is fine.
        assertNotNull(countSteps(CounterState(3, 0, t0), 3, 20_000, t0 + 6 * 60 * min, 0).span)
    }

    @Test fun `a span over midnight is split by time and adds up`() {
        val zone = ZoneId.of("America/Chicago")
        fun ms(d: Int, h: Int, m: Int) = LocalDateTime.of(2026, 12, d, h, m).atZone(zone).toInstant().toEpochMilli()
        val parts = splitAtMidnight(StepSpan(ms(10, 23, 30), ms(11, 0, 30), 1001), zone)
        assertEquals(2, parts.size)
        assertEquals(StepSpan(ms(10, 23, 30), ms(11, 0, 0), 501), parts[0])
        assertEquals(StepSpan(ms(11, 0, 0), ms(11, 0, 30), 500), parts[1])
        // Within one day: unchanged.
        val one = StepSpan(ms(10, 8, 0), ms(10, 8, 15), 40)
        assertEquals(listOf(one), splitAtMidnight(one, zone))
        // Over two midnights.
        val long = splitAtMidnight(StepSpan(ms(10, 12, 0), ms(12, 12, 0), 4800), zone)
        assertEquals(listOf(1200L, 2400L, 1200L), long.map { it.steps })
    }
}

class TypeStatusTest {
    @Test fun `asks about Samsung Health only when another app wrote the newest`() {
        val t = java.time.Instant.EPOCH
        assertTrue(app.openhealth.data.TypeStatus("Steps", true, t, "app.openpad").otherNewest)
        assertFalse(app.openhealth.data.TypeStatus("Steps", true, t, app.openhealth.data.SAMSUNG_HEALTH).otherNewest)
        assertFalse(app.openhealth.data.TypeStatus("Sleep", true, null, null).otherNewest)
    }
}
