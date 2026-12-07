package app.openhealth

import app.openhealth.data.*
import androidx.health.connect.client.records.ExerciseSessionRecord
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class ModelTest {
    @Test fun `overlap is what the sources counted beyond the de-duplicated total`() {
        val src = listOf(SourceSteps("com.sec.android.app.shealth", 9000), SourceSteps("app.openpad", 3000))
        assertEquals(2000, overlap(10000, src))
        assertEquals(0, overlap(12000, src))
        assertEquals(0, overlap(5000, emptyList()))
    }

    @Test fun `source names`() {
        assertEquals("Samsung Health", sourceName("com.sec.android.app.shealth"))
        assertEquals("OpenPad", sourceName("app.openpad.debug"))
        assertEquals("com.example.x", sourceName("com.example.x"))
        assertEquals("This phone", sourceName("com.android.healthconnect.phone.je8f9dac872be3aaab20b897ae2c2e844"))
    }

    @Test fun `workout naming and minutes`() {
        val w = Workout(Instant.ofEpochSecond(0), Instant.ofEpochSecond(1830), ExerciseSessionRecord.EXERCISE_TYPE_WALKING, null, "app.openpad")
        assertEquals("Walk", w.name); assertEquals(30, w.minutes); assertEquals("OpenPad", w.source)
        assertEquals("Treadmill walk", w.copy(title = "Treadmill walk").name)
        assertEquals("Workout", exerciseName(-1))
    }

    @Test fun formatting() {
        assertEquals("–", fmtDistance(null, true))
        assertEquals("1.00", fmtDistance(1609.344, true))
        assertEquals("2.50", fmtDistance(2500.0, false))
        assertEquals("45m", fmtMinutes(45)); assertEquals("1h 5m", fmtMinutes(65)); assertEquals("–", fmtMinutes(null))
    }

    private val today = LocalDate.of(2026, 12, 7)
    private fun hist(vararg steps: Long) = steps.mapIndexed { i, n -> DaySteps(today.minusDays((steps.size - 1 - i).toLong()), n) }

    @Test fun `streak counts back from today, or from yesterday until today is reached`() {
        assertEquals(3, streak(hist(1000, 9000, 9000, 9000), 8000, today))
        assertEquals(2, streak(hist(9000, 9000, 500), 8000, today))
        assertEquals(0, streak(hist(9000, 100, 500), 8000, today))
        assertEquals(0, streak(emptyList(), 8000, today))
    }

    @Test fun `average leaves out today`() {
        assertEquals(5000L, average(hist(4000, 6000, 99999), today))
        assertNull(average(hist(5), today))
    }

    @Test fun `week ending on a day`() {
        val h = hist(*LongArray(10) { it.toLong() })
        val w = weekEnding(h, today.minusDays(1))
        assertEquals(7, w.size); assertEquals(today.minusDays(1), w.last().date); assertEquals(8L, w.last().steps)
    }

    @Test fun pace() {
        assertEquals("15:00", fmtPace(900, 1609.344, true))
        assertNull(fmtPace(900, null, true))
        assertEquals("just now", fmtAgo(10)); assertEquals("5 min ago", fmtAgo(300))
    }
}
