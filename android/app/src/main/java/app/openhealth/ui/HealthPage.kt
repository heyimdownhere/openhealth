// The Health section: everything that isn't a workout, for one day.
package app.openhealth.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.openhealth.Actions
import app.openhealth.AppState
import app.openhealth.data.*
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

@Composable
fun ColumnScope.HealthPage(v: DayView, isToday: Boolean, today: LocalDate, state: AppState, actions: Actions) {
    val s = state.settings
    if (isToday) StoppedCards(warnings(state).filter { !it.kind.workout }, state, actions)
    if (s.shows(Card.INTAKE)) {
        val i = v.intake
        if (isToday || i?.isEmpty == false) {
            WaterCard(i, isToday, s.miles, actions)
            FoodCard(i, isToday, actions)
            if (isToday && i == null) Note("Water and food are saved in Health Connect on this phone, so your other apps can use them too.")
        } else Hint("No water or food logged this day.")
    }
    if (isToday && s.shows(Card.WEIGHT)) {
        var editProfile by remember { mutableStateOf(false) }
        val b = state.body
        if (b != null) WeightCard(b, state.height, s.miles) { editProfile = true }
        else if (state.bodyKnown) PromptCard("Add your height and weight",
            "Apps use them to work out calories and distance, and you'll see your weight trend and BMI here. Saved in Health Connect on this phone.",
            "Add", { editProfile = true })
        if (editProfile) ProfileSheet(state, actions) { editProfile = false }
    }
    val heart = v.vitals.heart
    val spo2 = v.vitals.spo2
    if (s.shows(Card.SLEEP)) v.vitals.sleep?.let { SleepCard(it) }
    if (s.shows(Card.HEART)) {
        if (heart != null) HeartCard(heart, spo2)
        else if (spo2 != null) Tile("BLOOD OXYGEN", "%.0f".format(spo2), "%", null, Modifier.fillMaxWidth())
    }
    if (isToday && s.shows(Card.HRV)) state.hrv?.let { HrvCard(it) }
    // Watch prompts only matter if some watch card is still shown.
    if (s.shows(Card.SLEEP) || s.shows(Card.HEART) || s.shows(Card.HRV)) {
        if (state.watchMissing) PromptCard("See your watch and body data",
            "Heart rate, sleep, blood oxygen, weight and body fat from your Galaxy Watch, read from Health Connect. Allow also asks to save the height, weight, water and food you enter there. It all stays on this phone.",
            "Allow", actions::connect)
        else if (isToday && v.vitals == Vitals())
            Note("No heart rate or sleep from your watch yet. Samsung Health shares them with Health Connect when it syncs; opening it usually helps.")
    }
    if (isToday) {
        // On a Monday nothing of this week is over yet: show last week.
        val monday = mondayOf(today)
        val now = weekSpan(monday, today)
        val thisWeek = now.days.isNotEmpty()
        Compared(if (thisWeek) now else weekSpan(monday.minusWeeks(1), today), 7, "week", state, actions, health = true,
            title = if (thisWeek) "THIS WEEK AND THE ONE BEFORE" else "LAST WEEK AND THE ONE BEFORE")
    }
    if (listOf(Card.INTAKE, Card.WEIGHT, Card.SLEEP, Card.HEART, Card.HRV).none(s::shows)) Hint("All health cards are turned off. Turn them on in Settings.")
}

/** The day's total of water or food, with room for buttons after it. */
@Composable
private fun TotalRow(total: String, detail: String, buttons: @Composable RowScope.() -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f).merged()) {
            Text(total, style = Numbers, fontSize = 22.sp)
            Note(detail)
        }
        buttons()
    }
}

/** Water: a glass per tap, "−" takes back the last one. */
@Composable
private fun WaterCard(i: Intake?, editable: Boolean, imperial: Boolean, actions: Actions) {
    val ml = i?.waterMl ?: 0.0
    Panel(gap = 10.dp) {
        Label("WATER")
        TotalRow(fmtGlasses(ml, imperial), fmtVolume(ml, imperial)) {
            if (editable) {
                val last = i?.lastWater
                PadButton("−", { last?.let(actions::removeWater) }, Modifier.width(56.dp), bg = LocalPal.current.line, enabled = last != null,
                    fontSize = 22.sp, label = "Take back the last glass")
                PadButton("+", { actions.addWater(glassMl(imperial)) }, Modifier.width(56.dp), primary = true, fontSize = 22.sp, label = "Add a glass of water")
            }
        }
    }
}

@Composable
private fun FoodCard(i: Intake?, editable: Boolean, actions: Actions) {
    var adding by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<FoodEntry?>(null) }
    val food = i?.food.orEmpty()
    Panel(gap = 10.dp) {
        Label("FOOD")
        TotalRow(i?.kcal?.let(::fmtKcal) ?: "–", when (food.size) { 0 -> "Nothing logged"; 1 -> "1 entry"; else -> "${food.size} entries" }) {
            if (editable) PadButton("Add food", { adding = true }, bg = LocalPal.current.line)
        }
        food.forEach { f ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { open = f }
                .padding(vertical = 6.dp).merged(), verticalAlignment = Alignment.CenterVertically) {
                Note(shortTime(f.at), Modifier.width(72.dp))
                Text(f.label, modifier = Modifier.weight(1f).padding(end = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                f.kcal?.let { Text(fmtKcal(it), style = Numbers, fontSize = 15.sp) }
            }
        }
    }
    if (adding) AddFoodSheet(actions) { adding = false }
    open?.let { FoodSheet(it, editable, actions) { open = null } }
}

@Composable
private fun AddFoodSheet(actions: Actions, onDismiss: () -> Unit) {
    val pal = LocalPal.current
    var name by remember { mutableStateOf("") }
    var kcal by remember { mutableStateOf("") }
    var meal by remember { mutableStateOf(defaultMeal(LocalTime.now())) }
    val k = parseKcal(kcal)
    val badK = kcal.isNotBlank() && k == null
    Sheet("Add food", onDismiss) {
        Label("WHAT")
        OutlinedTextField(
            value = name, onValueChange = { name = it.take(60) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("Oatmeal, coffee, a sandwich…", color = pal.dim) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            colors = fieldColors(), shape = RoundedCornerShape(14.dp),
        )
        Label("CALORIES (IF YOU KNOW THEM)")
        NumberField(kcal, { kcal = it.take(6) }, "kcal", Modifier.fillMaxWidth())
        if (badK) Note("Enter calories from 1 to 5,000.", color = pal.warn)
        Label("MEAL")
        Segmented(MEALS.map { it to mealName(it)!! }, meal) { meal = it }
        PadButton("Save", {
            actions.addFood(name.trim().ifEmpty { null }, k, meal)
            onDismiss()
        }, Modifier.fillMaxWidth(), primary = true, enabled = (name.isNotBlank() || k != null) && !badK, height = 56.dp)
        Note("Saved in Health Connect on this phone, marked as entered by hand. Nothing leaves the phone.")
    }
}

/** One food entry; OpenHealth's own entries can be deleted (today), other apps' are changed in that app. */
@Composable
private fun FoodSheet(f: FoodEntry, editable: Boolean, actions: Actions, onDismiss: () -> Unit) {
    val pal = LocalPal.current
    Sheet(f.label, onDismiss, details = true) {
        Note(listOfNotNull(shortTime(f.at), mealName(f.meal)?.takeIf { it != f.label }, f.kcal?.let(::fmtKcal), f.source).joinToString(" · "), size = 14.sp)
        when {
            f.mine && editable -> PadButton("Delete", { actions.removeFood(f); onDismiss() }, Modifier.fillMaxWidth(), bg = pal.stop)
            !f.mine -> Hint("Saved by ${f.source}: change or remove it there.")
        }
    }
}

/** Latest weight with its 30-day change, body fat, and the last 90 days as a line. */
@Composable
private fun WeightCard(b: Body, height: Height?, pounds: Boolean, onEdit: () -> Unit) {
    val now = Instant.now()
    Panel {
        Label("WEIGHT")
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.Bottom, modifier = Modifier.merged()) {
            Stat("${fmtWeight(b.latest.kg, pounds)} ${weightUnit(pounds)}", "${fmtAgoLong(Duration.between(b.latest.at, now).seconds)} · ${b.source}")
            weightChange(b.series)?.let { Stat(fmtWeightChange(it, pounds), "in 30 days") }
            b.fatPercent?.let { Stat("%.1f%%".format(it), "body fat") }
        }
        if (height != null) bmi(b.latest.kg, height.meters).let { Note("BMI %.1f · %s".format(it, bmiRange(it))) }
        val recent = b.series.filter { it.at.isAfter(now.minus(Duration.ofDays(90))) }.sortedBy { it.at }
        if (recent.size >= 2) {
            LineChart(recent.map { it.at.epochSecond to it.kg }, minSpan = 1.0, "Weight over the last 90 days")
            Note("Last 90 days", size = 11.sp)
        }
        PadButton(if (height == null) "Log weight · add height for BMI" else "Log weight", onEdit, Modifier.fillMaxWidth(), height = 44.dp)
    }
}

@Composable
private fun SleepCard(sl: Sleep) {
    val pal = LocalPal.current
    Panel(merge = true) {
        Label("SLEEP")
        Row(verticalAlignment = Alignment.Bottom) {
            Text(fmtMinutes(sl.asleepMinutes), style = Numbers, fontSize = 30.sp)
            Note("  ${shortTime(sl.start)} – ${shortTime(sl.end)} · ${sl.source}", Modifier.padding(bottom = 5.dp), oneLine = true)
        }
        if (sl.stages.isNotEmpty()) {
            val total = sl.stages.sumOf { it.minutes }.coerceAtLeast(1)
            Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp))) {
                sl.stages.forEach { st ->
                    Box(Modifier.weight(st.minutes.toFloat() / total).fillMaxHeight().background(stageColor(st.name, pal)))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                sl.stages.forEach { st ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(8.dp).height(8.dp).clip(RoundedCornerShape(4.dp)).background(stageColor(st.name, pal)))
                        Note(" ${st.name} ${fmtMinutes(st.minutes)}", size = 12.sp)
                    }
                }
            }
        }
    }
}

/** Shades of the accent, so the stages differ in lightness, not hue alone. */
private fun stageColor(name: String, pal: Pal) = when (name) {
    "Deep" -> pal.accent
    "Light" -> pal.accent.copy(alpha = 0.55f)
    "REM" -> pal.accent.copy(alpha = 0.3f)
    "Asleep" -> pal.accent.copy(alpha = 0.7f)
    else -> pal.dim
}

/** Resting heart rate and the day's range, plus each hour's low–high as a thin bar. */
@Composable
private fun HeartCard(h: HeartDay, spo2: Double?) {
    val pal = LocalPal.current
    Panel {
        Label("HEART RATE")
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), modifier = Modifier.merged()) {
            h.resting?.let { Stat("$it", "resting bpm") }
            if (h.min != null && h.max != null) Stat("${h.min}–${h.max}", "range bpm")
            spo2?.let { Stat("%.0f%%".format(it), "blood oxygen") }
        }
        val lo = h.hours.filterNotNull().minOfOrNull { it.first } ?: return@Panel
        val hi = h.hours.filterNotNull().maxOf { it.second }.coerceAtLeast(lo + 1)
        Canvas(Modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = "Heart rate by hour, ${h.min} to ${h.max} bpm" }) {
            val w = size.width / 24f
            fun y(bpm: Long) = size.height * (1f - (bpm - lo).toFloat() / (hi - lo))
            h.hours.forEachIndexed { i, p ->
                if (p == null) return@forEachIndexed
                val x = w * i + w / 2
                drawLine(pal.accent, Offset(x, y(p.second)), Offset(x, maxOf(y(p.first), y(p.second) + 3.dp.toPx())),
                    strokeWidth = (w * 0.5f).coerceAtMost(6.dp.toPx()), cap = StrokeCap.Round)
            }
        }
        Row { listOf("12 AM", "6 AM", "12 PM", "6 PM").forEach { Note(it, Modifier.weight(1f), size = 11.sp) } }
    }
}

/** Heart rate variability: the latest day against your own 30-day usual, and the daily line. */
@Composable
private fun HrvCard(h: Hrv) {
    val pal = LocalPal.current
    val today = LocalDate.now()
    val usual = h.usual
    val day = when (h.latest.date) { today -> "today"; today.minusDays(1) -> "yesterday"; else -> mediumDate(h.latest.date) }
    Panel {
        Label("HEART RATE VARIABILITY")
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), modifier = Modifier.merged()) {
            Stat("${Math.round(h.latest.ms)} ms", "average $day")
            usual?.let { Stat("${Math.round(it)} ms", "your usual (30 days)") }
        }
        if (usual != null) {
            val level = hrvLevel(h.latest.ms, usual)
            Text(hrvText(level), fontSize = 14.sp, color = if (level == HrvLevel.BELOW) pal.warn else pal.text)
        } else Note("Your usual shows after a few more days of readings.")
        if (h.days.size >= 2)
            LineChart(h.days.map { it.date.toEpochDay() to it.ms }, minSpan = 5.0, "Daily heart rate variability, last 30 days", usual)
        Note("Daily average from ${h.source}, last 30 days. Higher than your usual tends to mean rested, lower can mean strain. A trend, not a diagnosis.", size = 12.sp)
    }
}
