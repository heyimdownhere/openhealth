package app.openhealth

import app.openhealth.data.*
import androidx.health.connect.client.records.ExerciseSessionRecord
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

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
}
