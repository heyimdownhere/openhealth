package app.openhealth

import app.openhealth.data.REMINDER_DEFAULT
import app.openhealth.data.nextReminder
import app.openhealth.data.reminderText
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ReminderTest {
    private val zone = ZoneId.of("America/Chicago")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = LocalDateTime.of(y, mo, d, h, mi).atZone(zone)

    @Test fun `fires today while the time is ahead, else tomorrow`() {
        assertEquals(at(2026, 12, 10, 19, 0), nextReminder(at(2026, 12, 10, 8, 0), REMINDER_DEFAULT))
        assertEquals(at(2026, 12, 11, 19, 0), nextReminder(at(2026, 12, 10, 19, 0), REMINDER_DEFAULT))
        assertEquals(at(2026, 12, 11, 19, 0), nextReminder(at(2026, 12, 10, 18, 59, ).plusSeconds(30), REMINDER_DEFAULT)) // too close: the alarm that just fired
        assertEquals(at(2026, 12, 11, 7, 30), nextReminder(at(2026, 12, 10, 20, 0), 7 * 60 + 30))
    }

    @Test fun `keeps the wall-clock time across a daylight saving change`() {
        // US clocks go back on 2026-11-01.
        assertEquals(at(2026, 11, 1, 19, 0), nextReminder(at(2026, 10, 31, 20, 0), REMINDER_DEFAULT))
    }

    @Test fun `quiet once the goal is reached`() {
        assertNull(reminderText(8000, 8000))
        assertNull(reminderText(12000, 8000, "2:00 PM"))
    }

    @Test fun `says how many steps and minutes are left`() {
        val t = reminderText(5900, 8000)!!
        assertEquals("2,100 steps to go today", t.title)
        assertEquals("5,900 of 8,000 so far. About 25 minutes of walking.", t.body)
        assertFalse(reminderText(0, 20000)!!.body.contains("minutes")) // over two hours: no estimate
    }

    @Test fun `an old count says when it was taken`() {
        val t = reminderText(3000, 8000, "2:10 PM")!!
        assertEquals("Step goal check", t.title)
        assertTrue(t.body.startsWith("At 2:10 PM you were at 3,000 of 8,000 steps."))
    }
}
