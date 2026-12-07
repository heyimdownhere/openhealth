// The one screen: today's steps (counted once across all sources), where they
// came from, distance / calories / workout time, the last 7 days and recent workouts.
package app.openhealth.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.openhealth.Settings
import app.openhealth.Ui
import app.openhealth.data.DaySteps
import app.openhealth.data.Snapshot
import app.openhealth.data.ThemeChoice
import app.openhealth.data.Today
import app.openhealth.data.Workout
import app.openhealth.data.fmtDistance
import app.openhealth.data.fmtInt
import app.openhealth.data.fmtMinutes
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun TodayScreen(
    ui: Ui, settings: Settings,
    onConnect: () -> Unit, onRefresh: () -> Unit,
    onSettings: (goal: Int, miles: Boolean, theme: ThemeChoice) -> Unit,
) {
    val pal = LocalPal.current
    var showSettings by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(pal.bg).safeDrawingPadding().verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(48.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Today", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text(LocalDate.now().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)), color = pal.dim, fontSize = 13.sp)
            }
            IconText("↻", "Refresh", onRefresh)
            IconText("⚙", "Settings", { showSettings = true })
        }
        when (ui) {
            Ui.Loading -> Hint("Reading Health Connect…")
            Ui.Unavailable -> Hint("Health Connect isn't available on this phone. On Android 13, install Health Connect from the Play Store.")
            Ui.NeedsAccess -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Connect to Health Connect", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Hint("OpenHealth reads your steps, distance, calories and workouts from Health Connect, where Samsung Health (phone and Galaxy Watch) and OpenPad save them. Read only, and nothing leaves this phone.")
                PadButton("Allow access", onConnect, Modifier.fillMaxWidth(), bg = pal.accent, fg = pal.onAccent, height = 56.dp)
            }
            is Ui.Failed -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Hint("Couldn't read Health Connect: ${ui.message}")
                PadButton("Try again", onRefresh, Modifier.fillMaxWidth())
            }
            is Ui.Ready -> Ready(ui.data, settings)
        }
    }
    if (showSettings) SettingsSheet(settings, onSettings) { showSettings = false }
}

@Composable
private fun Ready(d: Snapshot, s: Settings) {
    StepsCard(d.today, s.goal)
    Sources(d.today)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tile("DISTANCE", fmtDistance(d.today.meters, s.miles), if (s.miles) "mi" else "km", Modifier.weight(1f))
        Tile("CALORIES", d.today.kcal?.let { fmtInt(Math.round(it)) } ?: "–", "kcal", Modifier.weight(1f))
        Tile("WORKOUTS", fmtMinutes(d.today.activeMinutes), null, Modifier.weight(1f))
    }
    Week(d.week, s.goal)
    Workouts(d.workouts, s)
}

@Composable
private fun Label(text: String) = Text(text, color = LocalPal.current.dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp)

@Composable
private fun Hint(text: String) = Text(text, color = LocalPal.current.dim, fontSize = 15.sp)

@Composable
private fun Bar(fraction: Float, modifier: Modifier = Modifier, height: Int = 10) {
    val pal = LocalPal.current
    Box(modifier.fillMaxWidth().height(height.dp).clip(RoundedCornerShape((height / 2).dp)).background(pal.line)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape((height / 2).dp)).background(pal.accent))
    }
}

@Composable
private fun StepsCard(t: Today, goal: Int) {
    val pal = LocalPal.current
    val pct = if (goal > 0) (t.steps * 100 / goal).toInt() else 0
    Column(verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "${fmtInt(t.steps)} of ${fmtInt(goal.toLong())} steps today" }) {
        Label("STEPS")
        Row(verticalAlignment = Alignment.Bottom) {
            Text(fmtInt(t.steps), style = Numbers, fontSize = 72.sp, lineHeight = 72.sp, letterSpacing = (-2).sp)
            Text("  / ${fmtInt(goal.toLong())}", color = pal.dim, fontSize = 17.sp, modifier = Modifier.padding(bottom = 10.dp).weight(1f))
            Text("$pct%", color = if (pct >= 100) pal.accent else pal.dim, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 10.dp))
        }
        Bar(t.steps.toFloat() / goal, height = 12)
    }
}

/** Where today's steps came from, and how many were counted by two sources but kept once. */
@Composable
private fun Sources(t: Today) {
    val pal = LocalPal.current
    if (t.sources.isEmpty()) return Hint("No steps in Health Connect yet today. Open Samsung Health once so it syncs.")
    Column(Modifier.clip(RoundedCornerShape(16.dp)).background(pal.panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Label("SOURCES")
        val max = t.sources.maxOf { it.steps }.coerceAtLeast(1)
        t.sources.forEach { src ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row {
                    Text(src.name, modifier = Modifier.weight(1f).padding(end = 8.dp), maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(fmtInt(src.steps), style = Numbers, fontSize = 15.sp)
                }
                Bar(src.steps.toFloat() / max, height = 6)
            }
        }
        if (t.overlap > 0) {
            Text("${fmtInt(t.overlap)} steps were counted by more than one source and are only counted once.", color = pal.dim, fontSize = 13.sp)
        }
    }
}

@Composable
private fun Tile(label: String, value: String, unit: String?, modifier: Modifier) {
    val pal = LocalPal.current
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(pal.panel).padding(12.dp).semantics(mergeDescendants = true) {}) {
        Label(label)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = Numbers, fontSize = 22.sp, maxLines = 1)
            if (unit != null) Text(" $unit", color = pal.dim, fontSize = 13.sp, modifier = Modifier.padding(bottom = 2.dp))
        }
    }
}

/** Seven bars, today last; a bar turns accent-coloured when it reaches the goal. */
@Composable
private fun Week(days: List<DaySteps>, goal: Int) {
    val pal = LocalPal.current
    val top = maxOf(goal.toLong(), days.maxOfOrNull { it.steps } ?: 0L).coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label("LAST 7 DAYS")
        Row(Modifier.fillMaxWidth().height(140.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            days.forEach { d ->
                val f = d.steps.toFloat() / top
                val hit = d.steps >= goal
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom) {
                    Text(if (d.steps >= 1000) "${d.steps / 1000}k" else "${d.steps}", color = pal.dim, fontSize = 11.sp)
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth().weight(1f, fill = false).fillMaxHeight(f.coerceAtLeast(0.02f))
                        .clip(RoundedCornerShape(6.dp)).background(if (hit) pal.accent else pal.line)
                        .semantics { contentDescription = "${d.date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())}: ${fmtInt(d.steps)} steps" })
                    Spacer(Modifier.height(6.dp))
                    Text(d.date.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()),
                        color = if (d.date == LocalDate.now()) pal.text else pal.dim, fontSize = 12.sp,
                        fontWeight = if (d.date == LocalDate.now()) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable
private fun Workouts(list: List<Workout>, s: Settings) {
    val pal = LocalPal.current
    val fmt = remember { DateTimeFormatter.ofPattern("EEE d MMM · h:mm a") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 24.dp)) {
        Label("WORKOUTS · LAST 14 DAYS")
        if (list.isEmpty()) Hint("No workouts in Health Connect yet.")
        list.forEach { w ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(pal.panel).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(w.name, fontWeight = FontWeight.SemiBold)
                    Text("${w.start.atZone(ZoneId.systemDefault()).format(fmt)} · ${w.source}", color = pal.dim, fontSize = 13.sp)
                }
                Text(fmtMinutes(w.minutes), style = Numbers, fontSize = 17.sp)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(s: Settings, onChange: (Int, Boolean, ThemeChoice) -> Unit, onDismiss: () -> Unit) {
    val pal = LocalPal.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = pal.panel2, contentColor = pal.text) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Settings", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Label("DAILY STEP GOAL")
            Choices(listOf(5000, 8000, 10000, 12000).map { it to fmtInt(it.toLong()) }, s.goal) { onChange(it, s.miles, s.theme) }
            Label("DISTANCE")
            Choices(listOf(true to "Miles", false to "Kilometres"), s.miles) { onChange(s.goal, it, s.theme) }
            Label("THEME")
            Choices(listOf(ThemeChoice.AUTO to "Auto", ThemeChoice.OLED to "OLED", ThemeChoice.NAVY to "Navy"), s.theme) { onChange(s.goal, s.miles, it) }
            Text("OpenHealth only reads from Health Connect and has no internet permission. Steps counted by two sources (say, your watch and OpenPad during a treadmill walk) are counted once, using Health Connect's priority list (Health Connect → Data and access → Steps).",
                color = pal.dim, fontSize = 13.sp)
            Spacer(Modifier.width(1.dp))
        }
    }
}
