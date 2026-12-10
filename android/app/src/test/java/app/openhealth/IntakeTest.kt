package app.openhealth

import app.openhealth.data.*
import androidx.health.connect.client.records.MealType
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalTime

class IntakeTest {
    private val t0 = Instant.parse("2026-12-10T12:00:00Z")

    @Test fun `water totals and the last glass OpenHealth saved`() {
        val i = Intake(true, true, listOf(
            WaterEntry("a", t0, 250.0, "app.openhealth"),
            WaterEntry("b", t0.plusSeconds(60), 500.0, "com.sec.android.app.shealth"),
            WaterEntry("c", t0.plusSeconds(30), 250.0, "app.openhealth.debug"),
        ), emptyList())
        assertEquals(1000.0, i.waterMl, 1e-9)
        assertEquals("c", i.lastWater?.id) // newest of our own, not Samsung Health's
        assertNull(i.kcal)
        assertNull(Intake(true, true, listOf(WaterEntry("b", t0, 1.0, "x")), emptyList()).lastWater)
    }

    @Test fun `food calories and labels`() {
        val food = listOf(
            FoodEntry("a", t0, "Oatmeal", 320.0, MealType.MEAL_TYPE_BREAKFAST, "app.openhealth"),
            FoodEntry("b", t0, null, 600.0, MealType.MEAL_TYPE_LUNCH, "com.sec.android.app.shealth"),
            FoodEntry("c", t0, "  ", null, MealType.MEAL_TYPE_UNKNOWN, "x"),
        )
        val i = Intake(true, true, emptyList(), food)
        assertEquals(920.0, i.kcal!!, 1e-9)
        assertEquals(listOf("Oatmeal", "Lunch", "Food"), food.map { it.label })
        assertTrue(food[0].mine); assertFalse(food[1].mine)
    }

    @Test fun `meal by time of day`() {
        assertEquals(MealType.MEAL_TYPE_BREAKFAST, defaultMeal(LocalTime.of(7, 30)))
        assertEquals(MealType.MEAL_TYPE_LUNCH, defaultMeal(LocalTime.of(12, 15)))
        assertEquals(MealType.MEAL_TYPE_SNACK, defaultMeal(LocalTime.of(15, 45)))
        assertEquals(MealType.MEAL_TYPE_DINNER, defaultMeal(LocalTime.of(19, 0)))
        assertEquals(MealType.MEAL_TYPE_SNACK, defaultMeal(LocalTime.of(23, 0)))
    }

    @Test fun `volume and glasses`() {
        assertEquals("750 ml", fmtVolume(750.0, false))
        assertEquals("1.25 L", fmtVolume(1250.0, false))
        assertEquals("1.5 L", fmtVolume(1500.0, false))
        assertEquals("2 L", fmtVolume(2000.0, false))
        assertEquals("40 fl oz", fmtVolume(5 * glassMl(true), true))
        assertEquals("5 glasses", fmtGlasses(1250.0, false)); assertEquals("1 glass", fmtGlasses(240.0, true))
        assertEquals("0 glasses", fmtGlasses(0.0, false))
    }

    @Test fun `calories entry`() {
        assertEquals(320.0, parseKcal(" 320 ")!!, 1e-9); assertEquals(12.5, parseKcal("12,5")!!, 1e-9)
        assertNull(parseKcal("")); assertNull(parseKcal("0")); assertNull(parseKcal("abc")); assertNull(parseKcal("9000"))
    }
}
