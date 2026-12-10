package app.openhealth

import app.openhealth.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class HrvTest {
    private val zone = ZoneId.of("America/Chicago")
    private fun p(d: Int, h: Int, ms: Double) = HrvPoint(LocalDateTime.of(2026, 12, d, h, 0).atZone(zone).toInstant(), ms)

    @Test fun `daily averages in local days, oldest first`() {
        // 23:00 local on the 9th is already the 10th in UTC: still counts for the 9th.
        val days = dailyHrv(listOf(p(10, 3, 40.0), p(9, 23, 30.0), p(9, 2, 50.0), p(10, 4, 60.0)), zone)
        assertEquals(listOf(HrvDay(LocalDate.of(2026, 12, 9), 40.0), HrvDay(LocalDate.of(2026, 12, 10), 50.0)), days)
    }

    @Test fun `usual needs three earlier days and leaves out the latest`() {
        fun d(i: Int, ms: Double) = HrvDay(LocalDate.of(2026, 12, i), ms)
        assertNull(Hrv(listOf(d(1, 40.0), d(2, 40.0), d(3, 80.0)), "x").usual)
        val h = Hrv(listOf(d(1, 40.0), d(2, 50.0), d(3, 60.0), d(4, 20.0)), "com.sec.android.app.shealth")
        assertEquals(50.0, h.usual!!, 1e-9); assertEquals(20.0, h.latest.ms, 1e-9); assertEquals("Samsung Health", h.source)
    }

    @Test fun `within ten percent is usual`() {
        assertEquals(HrvLevel.USUAL, hrvLevel(54.0, 50.0))
        assertEquals(HrvLevel.ABOVE, hrvLevel(56.0, 50.0))
        assertEquals(HrvLevel.BELOW, hrvLevel(44.0, 50.0))
        assertTrue(hrvText(HrvLevel.BELOW).startsWith("Below your usual"))
    }
}
