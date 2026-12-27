// The settings sheet, and the sheets it opens: height and weight, and what's in Health Connect.
package app.openhealth.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.openhealth.Actions
import app.openhealth.AppState
import app.openhealth.data.*
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun SettingsSheet(state: AppState, actions: Actions, onDismiss: () -> Unit) {
    val s = state.settings
    val pal = LocalPal.current
    val onChange = actions::setSettings
    val clip = LocalClipboardManager.current
    val ctx = LocalContext.current
    var editProfile by remember { mutableStateOf(false) }
    if (editProfile) ProfileSheet(state, actions) { editProfile = false }
    var showCheck by remember { mutableStateOf(false) }
    if (showCheck) DataCheckSheet(state, actions) { showCheck = false }
    Sheet("Settings", onDismiss) {
        Label("DAILY STEP GOAL")
        Stepper(fmtInt(s.goal.toLong()), s.goal, GOAL_STEP, GOAL_RANGE, "Lower goal", "Raise goal") { onChange(it, s.miles, s.theme) }
        ReminderSettings(state, actions)
        CardSettings(state, actions)
        Label("YOU")
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(pal.panel).clickable(role = Role.Button) { editProfile = true }
            .padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Height and weight", fontWeight = FontWeight.SemiBold)
                val height = state.height?.let { fmtHeight(it.meters, s.miles) } ?: "Height not set"
                val weight = state.body?.let { "${fmtWeight(it.latest.kg, s.miles)} ${weightUnit(s.miles)}" } ?: "weight not set"
                Note("$height · $weight", size = 14.sp)
            }
            Text("Edit ›", color = pal.dim)
        }
        Label("UNITS")
        Choices(listOf(true to "mi · lb", false to "km · kg"), s.miles) { onChange(s.goal, it, s.theme) }
        Label("THEME")
        Choices(listOf(ThemeChoice.AUTO to "Auto", ThemeChoice.OLED to "OLED", ThemeChoice.NAVY to "Navy"), s.theme) { onChange(s.goal, s.miles, it) }
        PhoneStepsSettings(state, actions)
        Label("YOUR DATA")
        PadButton("Export daily steps (CSV)", actions::exportCsv, Modifier.fillMaxWidth())
        PadButton("What's in Health Connect", { showCheck = true }, Modifier.fillMaxWidth())
        Label("TROUBLESHOOTING LOG")
        Note("App events only (no steps, heart rate or other health values). Stays on this phone unless you copy it.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PadButton("Copy log", {
                clip.setText(AnnotatedString(actions.logText()))
                Toast.makeText(ctx, "Log copied", Toast.LENGTH_SHORT).show()
            }, Modifier.weight(1f))
            PadButton("Clear", actions::clearLog, Modifier.weight(1f))
        }
        Note("OpenHealth reads from Health Connect and only saves the height, weight, water and food you enter (and your phone's steps, if you turn on step counting). It has no internet permission. Steps counted by two sources (say, your watch and OpenPad during a treadmill walk) are counted once, using Health Connect's priority list (Health Connect → Data and access → Steps).")
    }
}

/** On/off, the time in half-hour steps, and a fix when notifications are off. */
@Composable
private fun ReminderSettings(state: AppState, actions: Actions) {
    val s = state.settings
    Label("EVENING REMINDER")
    Note("One notification at this time on days you haven't reached your step goal yet. Nothing on days you have.")
    Choices(listOf(false to "Off", true to "On"), s.reminderOn) { actions.setReminder(it, s.reminderMinute) }
    if (!s.reminderOn) return
    val m = s.reminderMinute
    val time = LocalTime.of(m / 60, m % 60).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
    Stepper(time, m, REMINDER_STEP, REMINDER_RANGE, "Earlier", "Later", "Reminder at $time") {
        actions.setReminder(true, it)
    }
    if (!state.notifyAllowed) {
        Note("Notifications are off for OpenHealth, so the reminder can't show.", color = LocalPal.current.warn)
        PadButton("Turn on notifications", actions::openNotificationSettings, Modifier.fillMaxWidth())
    }
}

/** A switch per card. */
@Composable
private fun CardSettings(state: AppState, actions: Actions) {
    val pal = LocalPal.current
    Label("CARDS")
    Note("Choose which cards to show. Steps are always shown. Hidden cards keep their data (it's also left out of the week and month comparisons and the warnings); turn them back on any time.")
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(pal.panel)) {
        Card.entries.forEach { c ->
            val on = state.settings.shows(c)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .toggleable(value = on, role = Role.Switch) { actions.setCardShown(c, it) }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(c.label, Modifier.weight(1f), fontSize = 16.sp)
                Switch(
                    checked = on, onCheckedChange = null,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = pal.onAccent, checkedTrackColor = pal.accent,
                        uncheckedThumbColor = pal.dim, uncheckedTrackColor = pal.panel2, uncheckedBorderColor = pal.line,
                    ),
                )
            }
        }
    }
}

/** Says plainly how double counting is avoided, and what's wrong when it can't count. */
@Composable
private fun PhoneStepsSettings(state: AppState, actions: Actions) {
    val st = state.phoneSteps
    val warn = LocalPal.current.warn
    Label("PHONE STEP COUNTING")
    Note("Only for when Samsung Health no longer counts your phone's steps. When on, OpenHealth reads the phone's step sensor about every 15 minutes and saves the steps to Health Connect. Leave it off while Samsung Health counts them.")
    if (!st.hasSensor) return Note("This phone has no step sensor, so OpenHealth can't count steps on it.")
    Choices(listOf(false to "Off", true to "On"), state.settings.phoneSteps) { actions.setPhoneSteps(it) }
    Note("If two apps count the same walk, Health Connect keeps it once: from the app highest in its Steps priority list (Health Connect → Data and access → Steps). Today's breakdown still shows both.")
    if (!state.settings.phoneSteps) return
    when {
        !st.motionAllowed || st.problem == PhoneStepsProblem.MOTION -> {
            Note("The Physical activity permission is off, so no steps are counted.", color = warn)
            PadButton("Open app settings", actions::openAppSettings, Modifier.fillMaxWidth())
        }
        st.problem == PhoneStepsProblem.SAVE -> {
            Note("Couldn't save to Health Connect at the last check. The steps aren't lost: it tries again next time. Check that OpenHealth may write steps.", color = warn)
            PadButton("Open Health Connect", actions::openHealthConnect, Modifier.fillMaxWidth())
        }
        else -> Note(st.lastReadAt?.let { "Counting. Last checked ${fmtAgoLong(((System.currentTimeMillis() - it) / 1000).coerceAtLeast(0))}." }
            ?: "Counting starts from now: the first steps show up after the next check.")
    }
}

/** Which data types Health Connect has, who wrote the newest record and when: answers "is my watch syncing?". */
@Composable
fun DataCheckSheet(state: AppState, actions: Actions, onDismiss: () -> Unit) {
    val pal = LocalPal.current
    val samsung = state.samsungInstalled
    var reload by remember { mutableStateOf(0) }
    val list by produceState<List<TypeStatus>?>(null, reload) { value = null; value = actions.inventory() ?: emptyList() }
    val now = Instant.now()
    fun ago(t: Instant) = fmtAgoLong(Duration.between(t, now).seconds.coerceAtLeast(0))
    Sheet("What's in Health Connect", onDismiss, gap = 10.dp) {
        Note("The newest record of each kind in the last 30 days, and the app that saved it." +
            if (samsung) " When another app saved the newest, the line under it says whether Samsung Health saved any." else "", size = 14.sp)
        val l = list ?: return@Sheet Hint("Checking…")
        if (l.isEmpty()) {
            Hint("Couldn't read Health Connect.")
            PadButton("Try again", { reload++ }, Modifier.fillMaxWidth())
            return@Sheet
        }
        l.forEach { t ->
            Column(Modifier.fillMaxWidth().merged()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(t.name, modifier = Modifier.weight(1f))
                    val (text, color) = when {
                        !t.allowed -> "Not allowed" to pal.dim
                        t.newest == null -> "Nothing yet" to pal.warn
                        else -> "${t.source} · ${ago(t.newest)}" to pal.text
                    }
                    Note(text, Modifier.weight(1.3f), color, 14.sp, TextAlign.End, oneLine = true)
                }
                if (samsung && t.otherNewest)
                    Note("Samsung Health: " + (t.samsung?.let { ago(it) } ?: "nothing in 30 days"), Modifier.fillMaxWidth(), align = TextAlign.End)
                state.stopped.filter { it.kind.label == t.name }.forEach {
                    Note("${it.source} stopped: nothing since ${shortDate(it.last)}", Modifier.fillMaxWidth(), pal.warn, align = TextAlign.End)
                }
            }
        }
        val watch = setOf("Heart rate", "Sleep", "Blood oxygen", "Weight", "Body fat")
        if (l.any { it.allowed && it.newest == null && it.name in watch }) {
            Note("Nothing yet means no app has shared that kind of data. Samsung Health only shares the kinds switched on for Health Connect: open Samsung Health, then Settings → Health Connect (or Connected services), and check what it shares.")
            PadButton("Open Samsung Health", actions::openSamsung, Modifier.fillMaxWidth())
        }
        if (l.any { !it.allowed }) PadButton("Allow the rest", actions::connect, Modifier.fillMaxWidth())
        Note("Resting heart rate and heart rate variability are often empty: Samsung Health doesn't share them. The heart card then shows the day's range, and the variability card appears only if another app shares it.")
    }
}

fun shortDate(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern("EEE, MMM d"))

/** Type in height and weight; saved to Health Connect (as entered by hand) for every app to use. */
@Composable
fun ProfileSheet(state: AppState, actions: Actions, onDismiss: () -> Unit) {
    val warn = LocalPal.current.warn
    val imperial = state.settings.miles
    val h = state.height?.meters
    val inchesNow = h?.let { Math.round(it / M_PER_IN).toInt() }
    var ft by remember { mutableStateOf(inchesNow?.let { "${it / 12}" } ?: "") }
    var inch by remember { mutableStateOf(inchesNow?.let { "${it % 12}" } ?: "") }
    var cm by remember { mutableStateOf(h?.let { "${Math.round(it * 100)}" } ?: "") }
    val wNow = state.body?.latest?.kg?.let { fmtWeight(it, imperial) } ?: ""
    var w by remember { mutableStateOf(wNow) }
    val newH = if (imperial) parseHeightImperial(ft, inch) else parseHeightCm(cm)
    val newW = parseWeight(w, imperial)
    // Don't complain while the height is half typed (inches first, or feet not filled in yet).
    val heightTyped = if (imperial) ft.isNotBlank() else cm.length >= 3
    val hChanged = newH != null && (h == null || Math.abs(newH - h) > 0.004)
    val wChanged = newW != null && w.trim() != wNow
    val badH = heightTyped && newH == null
    val badW = w.isNotBlank() && newW == null
    Sheet("Height and weight", onDismiss) {
        Label("HEIGHT")
        if (imperial) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(ft, { ft = it.filter(Char::isDigit).take(1) }, "ft", Modifier.weight(1f), decimal = false)
            NumberField(inch, { inch = it.take(4) }, "in", Modifier.weight(1f))
        } else NumberField(cm, { cm = it.take(5) }, "cm", Modifier.fillMaxWidth())
        state.height?.let { Note("Now ${fmtHeight(it.meters, imperial)}, from ${it.source}") }
        if (badH) Note(if (imperial) "Enter feet and inches, like 5 and 10." else "Enter centimetres, like 178.", color = warn)
        Label("WEIGHT")
        NumberField(w, { w = it.take(6) }, weightUnit(imperial), Modifier.fillMaxWidth())
        state.body?.let { Note("Last ${fmtAgoLong(Duration.between(it.latest.at, Instant.now()).seconds)}, from ${it.source}. Saving adds today's reading.") }
        if (badW) Note("That doesn't look like a weight.", color = warn)
        PadButton("Save", {
            actions.saveProfile(if (hChanged) newH else null, if (wChanged) newW else null)
            onDismiss()
        }, Modifier.fillMaxWidth(), primary = true, enabled = (hChanged || wChanged) && !badH && !badW, height = 56.dp)
        Note("Saved in Health Connect on this phone, marked as entered by hand, so OpenPad, Samsung Health and your other apps can use them for calories and distance. Nothing leaves the phone.")
    }
}
