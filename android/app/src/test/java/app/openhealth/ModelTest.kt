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

    @Test fun `steps as a distance`() {
        assertEquals("≈ 0.9 mi", fmtStepsDistance(1932, 1.83, true))
        assertEquals("≈ 103 mi", fmtStepsDistance(219_378, 1.83, true))
        assertEquals("≈ 1.5 km", fmtStepsDistance(2000, null, false))
        assertEquals(stepsMeters(1000, null), stepsMeters(1000, 0.2), 0.0) // a typo for a height is ignored
        assertEquals("≈ 0.0 mi", fmtStepsDistance(0, 1.83, true))
    }

    @Test fun pace() {
        assertEquals("15:00", fmtPace(900, 1609.344, true))
        assertNull(fmtPace(900, null, true))
        assertEquals("just now", fmtAgo(10)); assertEquals("5 min ago", fmtAgo(300))
    }

    @Test fun `sleep summary groups stages and leaves out awake time`() {
        val S = androidx.health.connect.client.records.SleepSessionRecord
        val (asleep, stages) = sleepSummary(8 * 3600, listOf(
            StageSpan(S.STAGE_TYPE_DEEP, 3600), StageSpan(S.STAGE_TYPE_LIGHT, 4 * 3600),
            StageSpan(S.STAGE_TYPE_REM, 5400), StageSpan(S.STAGE_TYPE_AWAKE, 1200), StageSpan(S.STAGE_TYPE_AWAKE_IN_BED, 600)))
        assertEquals(60 + 240 + 90L, asleep)
        assertEquals(listOf("Deep", "Light", "REM", "Awake"), stages.map { it.name })
        assertEquals(30L, stages.last().minutes)
        assertEquals(480L to emptyList<StageMinutes>(), sleepSummary(8 * 3600, emptyList()))
    }

    @Test fun `month grid starts on Monday`() {
        val g = monthGrid(java.time.YearMonth.of(2026, 12)) // Dec 1 2026 is a Tuesday
        assertNull(g[0]); assertEquals(LocalDate.of(2026, 12, 1), g[1]); assertEquals(32, g.size)
    }

    @Test fun csv() {
        assertEquals("date,steps\n2026-12-06,5\n2026-12-07,9\n", stepsCsv(hist(5, 9)))
    }

    @Test fun `a source well above the total was left out by priority`() {
        val pad = SourceSteps("app.openpad", 7611)
        val src = listOf(pad, SourceSteps("com.android.healthconnect.phone.x", 1645), SourceSteps("com.sec.android.app.shealth", 1535))
        assertEquals(pad to 4486L, leftOut(3125, src))
        assertNull(leftOut(9000, src))                                   // OpenPad counted: ordinary overlap
        assertNull(leftOut(1000, listOf(SourceSteps("a", 1300))))       // small gap: not worth a warning
    }

    private val t0 = Instant.parse("2026-12-07T08:00:00Z")
    private fun w(daysAgo: Long, kg: Double) = WeightPoint(t0.minusSeconds(daysAgo * 86400), kg)

    @Test fun `weight change compares with the reading nearest 30 days back`() {
        assertEquals(-2.0, weightChange(listOf(w(0, 80.0), w(10, 81.0), w(29, 82.0), w(60, 90.0)))!!, 1e-9)
        assertNull(weightChange(listOf(w(0, 80.0), w(3, 81.0)))) // too recent to call a trend
        assertNull(weightChange(emptyList()))
        assertEquals(1.0, weightChange(listOf(w(20, 79.0), w(0, 80.0)))!!, 1e-9) // unsorted, 20 days counts
    }

    @Test fun `weight formatting`() {
        assertEquals("176.4", fmtWeight(80.0, true)); assertEquals("80.0", fmtWeight(80.0, false))
        assertEquals("−2.2 lb", fmtWeightChange(-1.0, true)); assertEquals("+0.5 kg", fmtWeightChange(0.5, false))
        assertEquals("no change", fmtWeightChange(0.01, false))
        assertEquals("yesterday", fmtAgoLong(90000)); assertEquals("4 days ago", fmtAgoLong(4 * 86400 + 5)); assertEquals("3 h ago", fmtAgoLong(3 * 3600))
    }

    @Test fun `height entry and display`() {
        val m = parseHeightImperial("5", "10")!!
        assertEquals(1.778, m, 1e-3); assertEquals("5 ft 10 in", fmtHeight(m, true)); assertEquals("178 cm", fmtHeight(m, false))
        assertEquals(1.78, parseHeightCm("178")!!, 1e-9)
        assertNull(parseHeightImperial("5", "12")); assertNull(parseHeightImperial("", "")); assertNull(parseHeightCm("17.8"))
        assertEquals(1.5367, parseHeightImperial("5", "0,5")!!, 1e-3)
    }

    @Test fun `weight entry and BMI`() {
        assertEquals(81.647, parseWeight("180", true)!!, 1e-3); assertEquals(80.5, parseWeight("80,5", false)!!, 1e-9)
        assertNull(parseWeight("5", false)); assertNull(parseWeight("abc", true))
        assertEquals(25.8, bmi(81.647, 1.778), 0.05); assertEquals("above the healthy range", bmiRange(25.8)); assertEquals("healthy range", bmiRange(22.0))
    }
}
