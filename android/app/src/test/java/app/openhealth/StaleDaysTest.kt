package app.openhealth

import app.openhealth.data.StaleDays
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class StaleDaysTest {
    private val today = LocalDate.of(2026, 12, 10)
    private val yesterday = today.minusDays(1)

    @Test fun `days never read are read, fresh cached days are not`() {
        val s = StaleDays()
        assertTrue(s.needsRead(today, cached = false))
        assertFalse(s.needsRead(today, cached = true))
    }

    @Test fun `a refresh marks cached days stale until each is read again`() {
        val s = StaleDays()
        s.markAll(listOf(today, yesterday))
        assertTrue(s.needsRead(yesterday, cached = true))
        s.read(today)
        assertFalse(s.needsRead(today, cached = true))
        assertTrue(s.needsRead(yesterday, cached = true))
        s.read(yesterday)
        assertFalse(s.needsRead(yesterday, cached = true))
    }

    @Test fun `days not cached at the refresh aren't marked`() {
        val s = StaleDays()
        s.markAll(listOf(today))
        assertFalse(s.needsRead(yesterday, cached = true))
    }
}
