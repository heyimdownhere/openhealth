// Water and food log: plain data and pure helpers (unit tested). Entries live in Health
// Connect (HydrationRecord, NutritionRecord), so other apps see them and nothing is kept
// anywhere else. OpenHealth can only remove the entries it saved itself.
package app.openhealth.data

import androidx.health.connect.client.records.MealType as M
import java.time.Instant
import java.time.LocalTime

const val ML_PER_FL_OZ = 29.5735295625
/** One glass: 250 ml, or 8 fl oz with miles · lb. */
fun glassMl(imperial: Boolean): Double = if (imperial) 8 * ML_PER_FL_OZ else 250.0

private fun mine(pkg: String) = pkg.startsWith("app.openhealth")

data class WaterEntry(val id: String, val at: Instant, val ml: Double, val pkg: String) {
    val mine: Boolean get() = mine(pkg)
}

data class FoodEntry(val id: String, val at: Instant, val name: String?, val kcal: Double?, val meal: Int, val pkg: String) {
    val mine: Boolean get() = mine(pkg)
    val source: String get() = sourceName(pkg)
    /** What to call it: its name, else the meal, else "Food". */
    val label: String get() = name?.trim()?.takeIf { it.isNotEmpty() } ?: mealName(meal) ?: "Food"
}

/** One day's water and food; [canWater] / [canFood] say whether reading them is allowed. */
data class Intake(val canWater: Boolean, val canFood: Boolean, val water: List<WaterEntry>, val food: List<FoodEntry>) {
    val waterMl: Double get() = water.sumOf { it.ml }
    /** Total calories, or null when no entry has any. */
    val kcal: Double? get() = food.mapNotNull { it.kcal }.takeIf { it.isNotEmpty() }?.sum()
    /** The newest water entry OpenHealth saved (what "−" takes away). */
    val lastWater: WaterEntry? get() = water.filter { it.mine }.maxByOrNull { it.at }
    val isEmpty: Boolean get() = water.isEmpty() && food.isEmpty()
}

fun mealName(type: Int): String? = when (type) {
    M.MEAL_TYPE_BREAKFAST -> "Breakfast"
    M.MEAL_TYPE_LUNCH -> "Lunch"
    M.MEAL_TYPE_DINNER -> "Dinner"
    M.MEAL_TYPE_SNACK -> "Snack"
    else -> null
}

val MEALS = listOf(M.MEAL_TYPE_BREAKFAST, M.MEAL_TYPE_LUNCH, M.MEAL_TYPE_DINNER, M.MEAL_TYPE_SNACK)

/** The meal you're most likely logging at [t]. */
fun defaultMeal(t: LocalTime): Int = when {
    t.isBefore(LocalTime.of(4, 0)) -> M.MEAL_TYPE_SNACK
    t.isBefore(LocalTime.of(10, 30)) -> M.MEAL_TYPE_BREAKFAST
    t.isBefore(LocalTime.of(14, 30)) -> M.MEAL_TYPE_LUNCH
    t.isBefore(LocalTime.of(17, 0)) -> M.MEAL_TYPE_SNACK
    t.isBefore(LocalTime.of(21, 30)) -> M.MEAL_TYPE_DINNER
    else -> M.MEAL_TYPE_SNACK
}

/** "750 ml", "1.25 L", or "42 fl oz". */
fun fmtVolume(ml: Double, imperial: Boolean): String = when {
    imperial -> "${Math.round(ml / ML_PER_FL_OZ)} fl oz"
    ml < 1000 -> "${Math.round(ml)} ml"
    else -> "%.2f".format(ml / 1000).trimEnd('0').trimEnd('.', ',') + " L"
}

/** Glasses in [ml], rounded: "1 glass", "5 glasses". */
fun fmtGlasses(ml: Double, imperial: Boolean): String {
    val n = Math.round(ml / glassMl(imperial))
    return if (n == 1L) "1 glass" else "$n glasses"
}

/** Calories typed in: a whole or decimal number from 1 to 5,000, else null. */
fun parseKcal(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 1.0..5000.0 }
