// Two sections: Workouts (steps and workouts by day, week or month) and Health (food, water, weight,
// sleep, heart). Swipe sideways (or use the arrows) for earlier ones; tap a
// day in Week or Month to open it; pull down to refresh. Steps are counted once across all sources by Health Connect.
package app.openhealth.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import app.openhealth.data.Card
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.openhealth.Access
import app.openhealth.Actions
import app.openhealth.AppState
import app.openhealth.HISTORY_DAYS
import app.openhealth.Settings
import app.openhealth.data.DayData
import app.openhealth.data.DaySteps
import app.openhealth.data.DayView
import app.openhealth.data.GOAL_RANGE
import app.openhealth.data.GOAL_STEP
import app.openhealth.data.REMINDER_RANGE
import app.openhealth.data.REMINDER_STEP
import app.openhealth.data.ThemeChoice
import app.openhealth.data.Workout
import app.openhealth.data.fmtAgo
import app.openhealth.data.fmtDistance
import app.openhealth.data.fmtInt
import app.openhealth.data.fmtMinutes
import app.openhealth.data.fmtPace
import app.openhealth.data.shownWith
import app.openhealth.data.streak
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

private const val SAMSUNG = "com.sec.android.app.shealth"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(state: AppState, actions: Actions) {
    val pal = LocalPal.current
    var showSettings by remember { mutableStateOf(false) }
    val view = LocalView.current
    LaunchedEffect(state.celebrate) {
        if (state.celebrate > 0) { view.performHapticFeedback(HapticFeedbackConstants.CONFIRM); actions.goalReached() }
    }
    Column(Modifier.fillMaxSize().background(pal.bg).safeDrawingPadding()) {
        if (state.access != Access.Ready) {
            Header("Today", LocalDate.now().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)), null, null, "day") { showSettings = true }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { NotReady(state.access, actions) }
        } else {
            Tabs(state, actions) { showSettings = true }
        }
    }
    if (showSettings) SettingsSheet(state, actions) { showSettings = false }
}

@Composable
private fun NotReady(access: Access, actions: Actions) {
    val pal = LocalPal.current
    when (access) {
        Access.Loading, Access.Ready -> Hint("Reading Health Connect…")
        Access.Unavailable -> Hint("Health Connect isn't available on this phone. On Android 13, install Health Connect from the Play Store.")
        Access.Needed -> {
            Text("Connect to Health Connect", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Hint("OpenHealth reads your steps, distance, calories and workouts from Health Connect, where Samsung Health (phone and Galaxy Watch) and OpenPad save them. It saves only what you type in (height, weight, water and food), plus your phone's own steps if you turn that on in Settings, and nothing leaves this phone.")
            PadButton("Allow access", actions::connect, Modifier.fillMaxWidth(), bg = pal.accent, fg = pal.onAccent, height = 56.dp)
        }
        is Access.Failed -> {
            Hint("Couldn't read Health Connect: ${access.message}")
            PadButton("Try again", actions::refresh, Modifier.fillMaxWidth())
        }
    }
}

/** The day's header with "Updated x min ago" (for today): its 30-second tick recomposes only this. */
@Composable
private fun DayHeader(title: String, date: LocalDate, updatedAt: Instant?, onPrev: (() -> Unit)?, onNext: (() -> Unit)?) {
    val now by produceState(Instant.now(), updatedAt) {
        value = Instant.now()
        if (updatedAt != null) while (true) { delay(30_000); value = Instant.now() }
    }
    val subtitle = buildString {
        append(date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)))
        updatedAt?.let { append(" · Updated ${fmtAgo(Duration.between(it, now).seconds)}") }
    }
    Header(title, subtitle, onPrev, onNext, "day")
}

@Composable
private fun Header(title: String, subtitle: String, onPrev: (() -> Unit)?, onNext: (() -> Unit)?, unit: String, onSettings: (() -> Unit)? = null) {
    val pal = LocalPal.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        if (onPrev != null) IconText("‹", "Previous $unit", onPrev)
        Column(Modifier.weight(1f).padding(horizontal = if (onPrev != null) 4.dp else 8.dp)) {
            Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = pal.dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onNext != null) IconText("›", "Next $unit", onNext)
        if (onSettings != null) IconText("⚙", "Settings", onSettings)
    }
}

private enum class Section(val label: String) { WORKOUTS("Workouts"), HEALTH("Health") }
private enum class Tab(val label: String) { DAY("Day"), WEEK("Week"), MONTH("Month") }

/** Weeks and months to look back on: each has its steps, and all but the oldest month one to compare with. */
private const val WEEKS = 51
private const val MONTHS = 12

/** The sections and tabs with their header. Day and Health show the same day; Week and Month keep their own place. */
@Composable
private fun Tabs(state: AppState, actions: Actions, onSettings: () -> Unit) {
    val today = remember(state.updatedAt) { LocalDate.now() }
    val scope = rememberCoroutineScope()
    var picked by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(Tab.DAY) }
    var section by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(Section.WORKOUTS) }
    val health = section == Section.HEALTH
    val tab = if (health) Tab.DAY else picked // Health goes day by day
    val days = rememberPagerState(initialPage = HISTORY_DAYS - 1) { HISTORY_DAYS }
    val weeks = rememberPagerState(initialPage = WEEKS - 1) { WEEKS }
    val months = rememberPagerState(initialPage = MONTHS - 1) { MONTHS }
    val pager = when (tab) { Tab.WEEK -> weeks; Tab.MONTH -> months; else -> days }
    fun back(p: PagerState, page: Int) = (p.pageCount - 1 - page).toLong()
    fun dateOf(page: Int): LocalDate = today.minusDays(back(days, page))
    fun mondayOf(page: Int): LocalDate = app.openhealth.data.mondayOf(today).minusWeeks(back(weeks, page))
    fun monthOf(page: Int): YearMonth = YearMonth.from(today).minusMonths(back(months, page))
    fun open(date: LocalDate) {
        picked = Tab.DAY
        scope.launch { days.scrollToPage((days.pageCount - 1 - ChronoUnit.DAYS.between(date, today)).toInt().coerceIn(0, days.pageCount - 1)) }
    }
    androidx.activity.compose.BackHandler(enabled = health || tab != Tab.DAY) { if (health) section = Section.WORKOUTS else picked = Tab.DAY }
    // Once the day the pager settled on is in, read the day before it too, so swiping back is instant.
    LaunchedEffect(days.settledPage) {
        val page = days.settledPage
        if (page == 0) return@LaunchedEffect
        val date = dateOf(page)
        snapshotFlow { state.days[date] != null }.first { it }
        actions.loadDay(date.minusDays(1))
    }

    val n = back(pager, pager.currentPage)
    val unit = when (tab) { Tab.WEEK -> "week"; Tab.MONTH -> "month"; else -> "day" }
    val prev = if (pager.currentPage > 0) ({ scope.launch { pager.animateScrollToPage(pager.currentPage - 1) }; Unit }) else null
    val next = if (n > 0) ({ scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }; Unit }) else null
    // Sections always come first, then the tabs inside one, then which day, week or month it is.
    SectionTabs(section, onSettings) { section = it }
    if (!health) Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 2.dp)) { Segmented(Tab.entries.map { it to it.label }, picked) { picked = it } }
    when (tab) {
        Tab.WEEK -> {
            val m = mondayOf(weeks.currentPage)
            val range = "${m.format(MONTH_DAY)} – ${m.plusDays(6).format(MONTH_DAY)}"
            Header(when (n) { 0L -> "This week"; 1L -> "Last week"; else -> "$n weeks ago" }, range, prev, next, unit)
        }
        Tab.MONTH -> {
            val m = monthOf(months.currentPage)
            Header(m.month.getDisplayName(TextStyle.FULL, Locale.getDefault()), "${m.year}" + if (n == 0L) " · so far" else "", prev, next, unit)
        }
        else -> {
            val d = dateOf(days.currentPage)
            val title = when (n) { 0L -> "Today"; 1L -> "Yesterday"; else -> d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()) }
            DayHeader(title, d, if (n == 0L) state.updatedAt else null, prev, next)
        }
    }
    val backTo = when (tab) { Tab.WEEK -> "Back to this week ›"; Tab.MONTH -> "Back to this month ›"; else -> "Back to today ›" }
    when (tab) {
        Tab.WEEK -> Pages(weeks, state, actions, backTo) { page ->
            WeekPage(mondayOf(page), today, state, actions, ::open)
        }
        Tab.MONTH -> Pages(months, state, actions, backTo) { page ->
            MonthPage(monthOf(page), today, compare = page > 0, state, actions, ::open)
        }
        else -> Pages(days, state, actions, backTo) { page ->
            val date = dateOf(page)
            // Reads the day if it isn't cached or went stale at the last refresh (the shown page stays).
            LaunchedEffect(date, state.updatedAt) { actions.loadDay(date) }
            val v = state.days[date]
            when {
                v != null && health -> HealthPage(v, date == today, today, state, actions)
                v != null -> DayContent(v, date == today, state, actions)
                state.failedDays[date] != null -> {
                    Hint("Couldn't read this day: ${state.failedDays[date]}")
                    PadButton("Try again", actions::refresh, Modifier.fillMaxWidth())
                }
                else -> Hint("Reading Health Connect…")
            }
        }
    }
}

/** Workouts or Health: the two halves of the app, underlined like Android's own tabs. */
@Composable
private fun SectionTabs(selected: Section, onSettings: () -> Unit, onPick: (Section) -> Unit) {
    val pal = LocalPal.current
    val tap = rememberTap()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Section.entries.forEach { t ->
            val sel = t == selected
            Column(Modifier.weight(1f).clickable(role = Role.Tab) { tap(); onPick(t) }
                .semantics(mergeDescendants = true) { contentDescription = t.label + if (sel) ", selected" else "" },
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.height(45.dp), contentAlignment = Alignment.Center) {
                    Text(t.label, fontSize = 17.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, color = if (sel) pal.text else pal.dim)
                }
                Box(Modifier.fillMaxWidth().height(3.dp).background(if (sel) pal.accent else pal.line))
            }
        }
        IconText("⚙", "Settings", onSettings)
    }
}

private val MONTH_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")

/** Pages to swipe between, each scrolling and pulling to refresh, with a way back to the newest one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Pages(pager: PagerState, state: AppState, actions: Actions, backTo: String, content: @Composable ColumnScope.(Int) -> Unit) {
    val pal = LocalPal.current
    val scope = rememberCoroutineScope()
    val last = pager.pageCount - 1
    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(isRefreshing = state.pulling, onRefresh = actions::refresh, modifier = Modifier.fillMaxSize()) {
            HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    content(page)
                    Spacer(Modifier.height(72.dp)) // room for the "Back to" button
                }
            }
        }
        if (pager.currentPage != last) {
            PadButton(backTo, { scope.launch { pager.animateScrollToPage(last) } }, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
                bg = pal.accent, fg = pal.onAccent, radius = 26.dp)
        }
    }
}

/** One Monday-to-Sunday week: its steps, a bar per day, and steps and walks against the week before. */
@Composable
private fun WeekPage(monday: LocalDate, today: LocalDate, state: AppState, actions: Actions, open: (LocalDate) -> Unit) {
    if (state.history.isEmpty()) return Hint("Reading Health Connect…")
    val goal = state.settings.goal
    val week = remember(state.history, monday) {
        val by = state.history.associate { it.date to it.steps }
        (0L..6L).map { monday.plusDays(it) }.map { DaySteps(it, by[it] ?: 0) }
    }
    PeriodSteps(week, state, today)
    Week(week, goal, today, open)
    if (!today.isBefore(monday) && !today.isAfter(monday.plusDays(6))) {
        val st = streak(state.history, goal, today)
        if (st > 1) Text("Goal reached $st days in a row", color = LocalPal.current.dim, fontSize = 14.sp)
    }
    Compared(app.openhealth.data.weekSpan(monday, today), 7, "week", state, actions)
}

/** One month: its steps, a calendar shaded by steps, and the month against the one before. */
@Composable
private fun MonthPage(month: YearMonth, today: LocalDate, compare: Boolean, state: AppState, actions: Actions, open: (LocalDate) -> Unit) {
    if (state.history.isEmpty()) return Hint("Reading Health Connect…")
    val goal = state.settings.goal
    PeriodSteps(remember(state.history, month) { state.history.filter { YearMonth.from(it.date) == month } }, state, today)
    Month(state.history, goal, month, today, open)
    // The oldest month has nothing before it to compare with.
    if (compare) Compared(app.openhealth.data.monthSpan(month, today), month.lengthOfMonth(), "month", state, actions)
}

/** The total steps of a week or month, and how often the goal was reached. */
@Composable
private fun PeriodSteps(days: List<DaySteps>, state: AppState, today: LocalDate) {
    val pal = LocalPal.current
    val goal = state.settings.goal
    val past = days.filter { !it.date.isAfter(today) }
    val total = past.sumOf { it.steps }
    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Label("STEPS")
        Row(verticalAlignment = Alignment.Bottom) {
            Text(fmtInt(total), style = Numbers, fontSize = 44.sp, lineHeight = 48.sp, maxLines = 1)
            Text(app.openhealth.data.fmtStepsDistance(total, state.height?.meters, state.settings.miles), fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(start = 12.dp, bottom = 6.dp))
        }
        Text("Goal reached on ${past.count { it.steps >= goal }} of ${past.size} ${if (past.size == 1) "day" else "days"}", color = pal.dim, fontSize = 14.sp)
    }
}

/** Everything that isn't a workout, for one day: water and food, weight, sleep, heart. */
@Composable
private fun ColumnScope.HealthPage(v: DayView, isToday: Boolean, today: LocalDate, state: AppState, actions: Actions) {
    val s = state.settings
    val pal = LocalPal.current
    if (isToday) warnings(state).filter { !it.kind.workout }.let { l -> StoppedCards(l, state, actions) }
    if (s.shows(Card.INTAKE)) {
        val i = v.intake
        if (isToday || i?.isEmpty == false) {
            WaterCard(i, isToday, s.miles, actions)
            FoodCard(i, isToday, actions)
            if (isToday && i == null) Text("Water and food are saved in Health Connect on this phone, so your other apps can use them too.", color = pal.dim, fontSize = 13.sp)
        } else Hint("No water or food logged this day.")
    }
    if (isToday && s.shows(Card.WEIGHT)) {
        var editProfile by remember { mutableStateOf(false) }
        val b = state.body
        if (b != null) WeightCard(b, state.height, s.miles) { editProfile = true }
        else if (state.bodyKnown) ProfilePrompt { editProfile = true }
        if (editProfile) ProfileSheet(state, actions) { editProfile = false }
    }
    if (s.shows(Card.SLEEP)) v.vitals.sleep?.let { SleepCard(it) }
    if (s.shows(Card.HEART)) v.vitals.heart?.let { HeartCard(it, v.vitals.spo2) }
    if (s.shows(Card.HEART) && v.vitals.heart == null && v.vitals.spo2 != null) Tile("BLOOD OXYGEN", "%.0f".format(v.vitals.spo2), "%", null, Modifier.fillMaxWidth())
    if (isToday && s.shows(Card.HRV)) state.hrv?.let { HrvCard(it) }
    // Watch prompts only matter if some watch card is still shown.
    val watchCards = s.shows(Card.SLEEP) || s.shows(Card.HEART) || s.shows(Card.HRV)
    if (watchCards && state.watchMissing) WatchCard(actions)
    if (watchCards && isToday && !state.watchMissing && v.vitals == app.openhealth.data.Vitals(null, null, null))
        Text("No heart rate or sleep from your watch yet. Samsung Health shares them with Health Connect when it syncs; opening it usually helps.",
            color = pal.dim, fontSize = 13.sp)
    if (isToday) {
        // On a Monday nothing of this week is over yet: show last week.
        val monday = app.openhealth.data.mondayOf(today)
        val now = app.openhealth.data.weekSpan(monday, today)
        val thisWeek = now.days.isNotEmpty()
        Compared(if (thisWeek) now else app.openhealth.data.weekSpan(monday.minusWeeks(1), today), 7, "week", state, actions, health = true,
            title = if (thisWeek) "THIS WEEK AND THE ONE BEFORE" else "LAST WEEK AND THE ONE BEFORE")
    }
    if (listOf(Card.INTAKE, Card.WEIGHT, Card.SLEEP, Card.HEART, Card.HRV).none(s::shows)) Hint("All health cards are turned off. Turn them on in Settings.")
}

private val app.openhealth.data.Kind.workout get() = this == app.openhealth.data.Kind.STEPS || this == app.openhealth.data.Kind.WORKOUTS

/** Stops to warn about: not dismissed, and not of a card that's turned off. */
@Composable
private fun warnings(state: AppState): List<app.openhealth.data.Stopped> {
    val s = state.settings
    return if (!s.shows(Card.STOPPED)) emptyList() else remember(state.stopped, state.dismissedStops, s.hidden) {
        state.stopped.filter { it.kind.shownWith(s.hidden) && it.key !in state.dismissedStops }
    }
}

@Composable
private fun StoppedCards(l: List<app.openhealth.data.Stopped>, state: AppState, actions: Actions) =
    app.openhealth.data.toWarn(l, emptySet()).forEach { (name, stops) -> StoppedCard(name, stops, state, actions) }

/** One day's steps, where they came from, and its workouts. */
@Composable
private fun ColumnScope.DayContent(
    v: DayView, isToday: Boolean, state: AppState, actions: Actions,
) {
    val s = state.settings
    val d = v.day
    val warn = if (isToday) warnings(state).filter { it.kind.workout } else emptyList()
    // The stopped card says the same and more when Samsung Health's steps have been gone for days.
    val samsungStopped = warn.any { it.source == app.openhealth.data.sourceName(SAMSUNG) && it.kind == app.openhealth.data.Kind.STEPS }
    if (isToday && state.samsungInstalled && !samsungStopped && d.sources.none { it.pkg == SAMSUNG }) SamsungCard(actions)
    StepsCard(d, s.goal, app.openhealth.data.fmtStepsDistance(d.steps, state.height?.meters, s.miles))
    Sources(d, actions)
    StoppedCards(warn, state, actions)
    // Same height for all three tiles, whichever has the extra line.
    if (s.shows(Card.ACTIVITY)) Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tile("DISTANCE", fmtDistance(d.meters, s.miles), if (s.miles) "mi" else "km", "recorded", Modifier.weight(1f))
        Tile("ACTIVE CAL", d.activeKcal?.let { fmtInt(Math.round(it)) } ?: "–", "kcal",
            d.totalKcal?.let { "${fmtInt(Math.round(it))} total" }, Modifier.weight(1f))
        Tile("WORKOUTS", fmtMinutes(d.workoutMinutes ?: 0), null, null, Modifier.weight(1f))
    }
    if (s.shows(Card.WORKOUTS)) Workouts(v.workouts, s, actions)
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

/** Shown when Samsung Health hasn't written any steps today (so watch steps are missing). */
@Composable
private fun SamsungCard(actions: Actions) {
    val pal = LocalPal.current
    Column(Modifier.clip(RoundedCornerShape(16.dp)).background(pal.panel2).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Samsung Health hasn't shared steps today", fontWeight = FontWeight.SemiBold, color = pal.warn)
        Text("Your watch steps reach OpenHealth through Samsung Health. Opening it usually makes it sync.", color = pal.dim, fontSize = 14.sp)
        PadButton("Open Samsung Health", actions::openSamsung, Modifier.fillMaxWidth())
    }
}

@Composable
private fun StepsCard(d: DayData, goal: Int, far: String) {
    val pal = LocalPal.current
    val pct = if (goal > 0) (d.steps * 100 / goal).toInt() else 0
    val hit = d.steps >= goal
    Column(verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "${fmtInt(d.steps)} of ${fmtInt(goal.toLong())} steps, $pct percent, $far" }) {
        Label("STEPS")
        Row(verticalAlignment = Alignment.Bottom) {
            Text(fmtInt(d.steps), style = Numbers, fontSize = 72.sp, lineHeight = 72.sp, letterSpacing = (-2).sp,
                color = if (hit) pal.accent else pal.text)
            Column(Modifier.padding(start = 10.dp, bottom = 10.dp)) {
                Text(far, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text("/ ${fmtInt(goal.toLong())} · $pct%", color = if (hit) pal.accent else pal.dim, fontSize = 17.sp, maxLines = 1)
            }
        }
        Bar(d.steps.toFloat() / goal, height = 12)
    }
}

/** Where the day's steps came from, and how many were counted by two sources but kept once. */
@Composable
private fun Sources(d: DayData, actions: Actions) {
    val pal = LocalPal.current
    if (d.sources.isEmpty()) return Hint("No steps in Health Connect for this day.")
    Column(Modifier.clip(RoundedCornerShape(16.dp)).background(pal.panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Label("SOURCES")
        val max = d.sources.maxOf { it.steps }.coerceAtLeast(1)
        d.sources.forEach { src ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.semantics(mergeDescendants = true) {}) {
                Row {
                    Text(src.name, modifier = Modifier.weight(1f).padding(end = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(fmtInt(src.steps), style = Numbers, fontSize = 15.sp)
                }
                Bar(src.steps.toFloat() / max, height = 6)
            }
        }
        val lost = app.openhealth.data.leftOut(d.steps, d.sources)
        if (lost != null) {
            val (src, n) = lost
            val others = d.sources.filter { it.pkg != src.pkg }.joinToString(" and ") { it.name }
            Text("About ${fmtInt(n)} of ${src.name}'s steps aren't in the total", fontWeight = FontWeight.SemiBold, color = pal.warn)
            Text("When two apps record the same minutes, Health Connect keeps only the one higher in its priority list, even if it counted fewer steps. " +
                "$others ${if (d.sources.size > 2) "are" else "is"} above ${src.name} there. Move ${src.name} to the top: " +
                "Health Connect → Data and access → Steps → Data sources and priority.", color = pal.dim, fontSize = 13.sp)
            PadButton("Open Health Connect", actions::openHealthConnect, Modifier.fillMaxWidth())
        } else if (d.overlap > 0) {
            Text("${fmtInt(d.overlap)} steps were recorded by more than one app for the same minutes; Health Connect counts those minutes once, from the app highest in its priority list.",
                color = pal.dim, fontSize = 13.sp)
        }
    }
}

@Composable
private fun Tile(label: String, value: String, unit: String?, sub: String?, modifier: Modifier) {
    val pal = LocalPal.current
    Column(modifier.fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(pal.panel).padding(12.dp).semantics(mergeDescendants = true) {}) {
        Label(label)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = Numbers, fontSize = 22.sp, maxLines = 1)
            if (unit != null) Text(" $unit", color = pal.dim, fontSize = 13.sp, modifier = Modifier.padding(bottom = 2.dp))
        }
        if (sub != null) Text(sub, color = pal.dim, fontSize = 12.sp, maxLines = 1)
    }
}

private fun short(n: Long): String = when {
    n < 1000 -> "$n"
    n < 10_000 -> "%.1fk".format(n / 1000.0).replace(".0k", "k")
    else -> "${n / 1000}k"
}

/** A bar per day from Monday to Sunday, a dashed goal line, tap a bar to open that day. */
@Composable
private fun Week(days: List<DaySteps>, goal: Int, today: LocalDate, onPick: (LocalDate) -> Unit) {
    val pal = LocalPal.current
    val top = maxOf(goal.toLong(), days.maxOfOrNull { it.steps } ?: 0L).coerceAtLeast(1)
    val tap = rememberTap()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().height(120.dp)) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                days.forEach { d ->
                    val sel = d.date == today
                    val future = d.date.isAfter(today)
                    val hit = d.steps >= goal
                    Box(Modifier.weight(1f).fillMaxHeight().then(if (future) Modifier else Modifier.clickable(role = Role.Button) { tap(); onPick(d.date) })
                        .semantics(mergeDescendants = true) {
                            contentDescription = "${d.date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())}: ${fmtInt(d.steps)} steps"
                        }, contentAlignment = Alignment.BottomCenter) {
                        if (!future) Box(Modifier.fillMaxWidth().fillMaxHeight((d.steps.toFloat() / top).coerceIn(0.02f, 1f))
                            .clip(RoundedCornerShape(6.dp))
                            .background(when { hit -> pal.accent; sel -> pal.dim; else -> pal.line }))
                    }
                }
            }
            Canvas(Modifier.fillMaxSize()) {
                val y = size.height * (1f - goal.toFloat() / top)
                drawLine(pal.text.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            days.forEach { d ->
                val sel = d.date == today
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(d.date.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), fontSize = 13.sp,
                        color = if (sel) pal.text else pal.dim, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal)
                    Text(if (d.date.isAfter(today)) "" else short(d.steps), fontSize = 11.sp, color = pal.dim)
                }
            }
        }
    }
}

@Composable
private fun Workouts(list: List<Workout>, s: Settings, actions: Actions) {
    val pal = LocalPal.current
    val fmt = remember { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT) }
    var open by remember { mutableStateOf<Workout?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label("WORKOUTS")
        if (list.isEmpty()) Hint("No workouts this day.")
        list.forEach { w ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(pal.panel).clickable(role = Role.Button) { open = w }
                .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(w.name, fontWeight = FontWeight.SemiBold)
                    Text("${w.start.atZone(ZoneId.systemDefault()).format(fmt)} · ${w.source}", color = pal.dim, fontSize = 13.sp)
                }
                Text(fmtMinutes(w.minutes), style = Numbers, fontSize = 17.sp)
                Text("  ›", color = pal.dim, fontSize = 20.sp)
            }
        }
    }
    open?.let { WorkoutSheet(it, s, actions) { open = null } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkoutSheet(w: Workout, s: Settings, actions: Actions, onDismiss: () -> Unit) {
    val pal = LocalPal.current
    val stats by produceState<app.openhealth.data.WorkoutStats?>(null, w) { value = actions.workoutStats(w) }
    val zone = ZoneId.systemDefault()
    val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = pal.panel2, contentColor = pal.text) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(w.name, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("${w.start.atZone(zone).toLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))} · " +
                "${w.start.atZone(zone).format(time)} – ${w.end.atZone(zone).format(time)} · ${w.source}", color = pal.dim, fontSize = 14.sp)
            val st = stats
            val unit = if (s.miles) "mi" else "km"
            val rows = buildList {
                add("Duration" to fmtMinutes(w.minutes))
                st?.meters?.let { add("Distance" to "${fmtDistance(it, s.miles)} $unit") }
                st?.steps?.takeIf { it > 0 }?.let { add("Steps" to fmtInt(it)) }
                fmtPace(w.seconds, st?.meters, s.miles)?.let { add("Average pace" to "$it /$unit") }
                st?.activeKcal?.let { add("Active calories" to "${fmtInt(Math.round(it))} kcal") }
                st?.totalKcal?.let { add("Total calories" to "${fmtInt(Math.round(it))} kcal") }
            }
            rows.forEach { (k, v) ->
                Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                    Text(k, color = pal.dim, modifier = Modifier.weight(1f))
                    Text(v, style = Numbers, fontSize = 17.sp)
                }
            }
            if (st == null) Hint("Reading details…")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(state: AppState, actions: Actions, onDismiss: () -> Unit) {
    val s = state.settings
    val pal = LocalPal.current
    var editProfile by remember { mutableStateOf(false) }
    if (editProfile) ProfileSheet(state, actions) { editProfile = false }
    val onChange = actions::setSettings
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var showCheck by remember { mutableStateOf(false) }
    if (showCheck) DataCheckSheet(actions, state.samsungInstalled, state.stopped) { showCheck = false }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = pal.panel2, contentColor = pal.text) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Settings", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Label("DAILY STEP GOAL")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PadButton("−", { onChange(s.goal - GOAL_STEP, s.miles, s.theme) }, Modifier.width(64.dp),
                    enabled = s.goal - GOAL_STEP >= GOAL_RANGE.first, fontSize = 24.sp, label = "Lower goal")
                Text(fmtInt(s.goal.toLong()), style = Numbers, fontSize = 28.sp, modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                PadButton("+", { onChange(s.goal + GOAL_STEP, s.miles, s.theme) }, Modifier.width(64.dp),
                    enabled = s.goal + GOAL_STEP <= GOAL_RANGE.last, fontSize = 24.sp, label = "Raise goal")
            }
            ReminderSettings(state, actions)
            CardSettings(state, actions)
            Label("YOU")
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(pal.panel).clickable(role = Role.Button) { editProfile = true }
                .padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Height and weight", fontWeight = FontWeight.SemiBold)
                    Text(listOf(
                        state.height?.let { app.openhealth.data.fmtHeight(it.meters, s.miles) } ?: "Height not set",
                        state.body?.let { "${app.openhealth.data.fmtWeight(it.latest.kg, s.miles)} ${if (s.miles) "lb" else "kg"}" } ?: "weight not set",
                    ).joinToString(" · "), color = pal.dim, fontSize = 14.sp)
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
            Text("App events only (no steps, heart rate or other health values). Stays on this phone unless you copy it.", color = pal.dim, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PadButton("Copy log", {
                    clip.setText(androidx.compose.ui.text.AnnotatedString(actions.logText()))
                    android.widget.Toast.makeText(ctx, "Log copied", android.widget.Toast.LENGTH_SHORT).show()
                }, Modifier.weight(1f))
                PadButton("Clear", actions::clearLog, Modifier.weight(1f))
            }
            Text("OpenHealth reads from Health Connect and only saves the height, weight, water and food you enter (and your phone's steps, if you turn on step counting). It has no internet permission. Steps counted by two sources (say, your watch and OpenPad during a treadmill walk) are counted once, using Health Connect's priority list (Health Connect → Data and access → Steps).",
                color = pal.dim, fontSize = 13.sp)
        }
    }
}

/** Settings → Cards: a switch per card. Steps always stay. */
@Composable
private fun CardSettings(state: AppState, actions: Actions) {
    val s = state.settings
    val pal = LocalPal.current
    Label("CARDS")
    Text("Choose which cards to show. Steps are always shown. Hidden cards keep their data (it's also left out of the week and month comparisons and the warnings); turn them back on any time.",
        color = pal.dim, fontSize = 13.sp)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(pal.panel)) {
        Card.entries.forEach { c ->
            val on = s.shows(c)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .toggleable(value = on, role = Role.Switch) { actions.setCardShown(c, it) }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(c.label, Modifier.weight(1f), fontSize = 16.sp)
                androidx.compose.material3.Switch(
                    checked = on, onCheckedChange = null,
                    colors = androidx.compose.material3.SwitchDefaults.colors(
                        checkedThumbColor = pal.onAccent, checkedTrackColor = pal.accent,
                        uncheckedThumbColor = pal.dim, uncheckedTrackColor = pal.panel2, uncheckedBorderColor = pal.line,
                    ),
                )
            }
        }
    }
}

/**
 * Settings → phone step counting: off by default, for when Samsung Health no longer counts the
 * phone's steps. Says plainly how double counting is avoided, and what's wrong when it can't count.
 */
@Composable
private fun PhoneStepsSettings(state: AppState, actions: Actions) {
    val s = state.settings
    val st = state.phoneSteps
    val pal = LocalPal.current
    Label("PHONE STEP COUNTING")
    Text("Only for when Samsung Health no longer counts your phone's steps. When on, OpenHealth reads the phone's step sensor about every 15 minutes and saves the steps to Health Connect. Leave it off while Samsung Health counts them.",
        color = pal.dim, fontSize = 13.sp)
    if (!st.hasSensor) {
        Text("This phone has no step sensor, so OpenHealth can't count steps on it.", color = pal.dim, fontSize = 13.sp)
        return
    }
    Choices(listOf(false to "Off", true to "On"), s.phoneSteps) { actions.setPhoneSteps(it) }
    Text("If two apps count the same walk, Health Connect keeps it once: from the app highest in its Steps priority list (Health Connect → Data and access → Steps). Today's breakdown still shows both.",
        color = pal.dim, fontSize = 13.sp)
    if (!s.phoneSteps) return
    when {
        !st.motionAllowed || st.problem == app.openhealth.data.PhoneStepsProblem.MOTION -> {
            Text("The Physical activity permission is off, so no steps are counted.", color = pal.warn, fontSize = 13.sp)
            PadButton("Open app settings", actions::openAppSettings, Modifier.fillMaxWidth())
        }
        st.problem == app.openhealth.data.PhoneStepsProblem.SAVE -> {
            Text("Couldn't save to Health Connect at the last check. The steps aren't lost: it tries again next time. Check that OpenHealth may write steps.",
                color = pal.warn, fontSize = 13.sp)
            PadButton("Open Health Connect", actions::openHealthConnect, Modifier.fillMaxWidth())
        }
        else -> Text(st.lastReadAt?.let { "Counting. Last checked ${app.openhealth.data.fmtAgoLong(((System.currentTimeMillis() - it) / 1000).coerceAtLeast(0))}." }
            ?: "Counting starts from now: the first steps show up after the next check.", color = pal.dim, fontSize = 13.sp)
    }
}

/** Settings → evening reminder: on/off, the time in half-hour steps, and a fix when notifications are off. */
@Composable
private fun ReminderSettings(state: AppState, actions: Actions) {
    val s = state.settings
    val pal = LocalPal.current
    Label("EVENING REMINDER")
    Text("One notification at this time on days you haven't reached your step goal yet. Nothing on days you have.",
        color = pal.dim, fontSize = 13.sp)
    Choices(listOf(false to "Off", true to "On"), s.reminderOn) { actions.setReminder(it, s.reminderMinute) }
    if (!s.reminderOn) return
    val m = s.reminderMinute
    val time = java.time.LocalTime.of(m / 60, m % 60).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PadButton("−", { actions.setReminder(true, m - REMINDER_STEP) }, Modifier.width(64.dp),
            enabled = m - REMINDER_STEP >= REMINDER_RANGE.first, fontSize = 24.sp, label = "Earlier")
        Text(time, style = Numbers, fontSize = 28.sp, modifier = Modifier.weight(1f).semantics { contentDescription = "Reminder at $time" },
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        PadButton("+", { actions.setReminder(true, m + REMINDER_STEP) }, Modifier.width(64.dp),
            enabled = m + REMINDER_STEP <= REMINDER_RANGE.last, fontSize = 24.sp, label = "Later")
    }
    if (!state.notifyAllowed) {
        Text("Notifications are off for OpenHealth, so the reminder can't show.", color = pal.warn, fontSize = 13.sp)
        PadButton("Turn on notifications", actions::openNotificationSettings, Modifier.fillMaxWidth())
    }
}

/** Offered when heart rate, sleep and blood oxygen aren't allowed yet. */
@Composable
private fun WatchCard(actions: Actions) {
    val pal = LocalPal.current
    Column(Modifier.clip(RoundedCornerShape(16.dp)).background(pal.panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("See your watch and body data", fontWeight = FontWeight.SemiBold)
        Text("Heart rate, sleep, blood oxygen, weight and body fat from your Galaxy Watch, read from Health Connect. Read only, stays on this phone.", color = pal.dim, fontSize = 14.sp)
        PadButton("Allow", actions::connect, Modifier.fillMaxWidth(), bg = pal.accent, fg = pal.onAccent)
    }
}

private val sleepTime: DateTimeFormatter = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)

@Composable
private fun SleepCard(sl: app.openhealth.data.Sleep) {
    val pal = LocalPal.current
    val zone = ZoneId.systemDefault()
    Column(Modifier.clip(RoundedCornerShape(16.dp)).background(pal.panel).padding(14.dp).semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label("SLEEP")
        Row(verticalAlignment = Alignment.Bottom) {
            Text(fmtMinutes(sl.asleepMinutes), style = Numbers, fontSize = 30.sp)
            Text("  ${sl.start.atZone(zone).format(sleepTime)} – ${sl.end.atZone(zone).format(sleepTime)} · ${sl.source}",
                color = pal.dim, fontSize = 13.sp, modifier = Modifier.padding(bottom = 5.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (sl.stages.isNotEmpty()) {
            val total = sl.stages.sumOf { it.minutes }.coerceAtLeast(1)
            // One bar split by stage; shades of the accent so they differ in lightness, not hue alone.
            Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp))) {
                sl.stages.forEach { st ->
                    Box(Modifier.weight(st.minutes.toFloat() / total).fillMaxHeight().background(stageColor(st.name, pal)))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                sl.stages.forEach { st ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(8.dp).height(8.dp).clip(RoundedCornerShape(4.dp)).background(stageColor(st.name, pal)))
                        Text(" ${st.name} ${fmtMinutes(st.minutes)}", fontSize = 12.sp, color = pal.dim)
                    }
                }
            }
        }
    }
}

private fun stageColor(name: String, pal: Pal) = when (name) {
    "Deep" -> pal.accent
    "Light" -> pal.accent.copy(alpha = 0.55f)
    "REM" -> pal.accent.copy(alpha = 0.3f)
    "Asleep" -> pal.accent.copy(alpha = 0.7f)
    else -> pal.dim
}

/** Today's heart rate: resting and range, plus each hour's low–high as a thin bar. */
@Composable
private fun HeartCard(h: app.openhealth.data.HeartDay, spo2: Double?) {
    val pal = LocalPal.current
    Column(Modifier.clip(RoundedCornerShape(16.dp)).background(pal.panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label("HEART RATE")
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), modifier = Modifier.semantics(mergeDescendants = true) {}) {
            h.resting?.let { Stat("$it", "resting bpm") }
            if (h.min != null && h.max != null) Stat("${h.min}–${h.max}", "range bpm")
            spo2?.let { Stat("%.0f%%".format(it), "blood oxygen") }
        }
        val lo = h.hours.filterNotNull().minOfOrNull { it.first } ?: return@Column
        val hi = h.hours.filterNotNull().maxOf { it.second }.coerceAtLeast(lo + 1)
        Canvas(Modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = "Heart rate by hour, ${h.min} to ${h.max} bpm" }) {
            val w = size.width / 24f
            h.hours.forEachIndexed { i, p ->
                if (p == null) return@forEachIndexed
                val y1 = size.height * (1f - (p.second - lo).toFloat() / (hi - lo))
                val y2 = size.height * (1f - (p.first - lo).toFloat() / (hi - lo))
                drawLine(pal.accent, Offset(w * i + w / 2, y1), Offset(w * i + w / 2, maxOf(y2, y1 + 3.dp.toPx())),
                    strokeWidth = (w * 0.5f).coerceAtMost(6.dp.toPx()), cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
        }
        Row { listOf("12 AM", "6 AM", "12 PM", "6 PM").forEach { Text(it, fontSize = 11.sp, color = pal.dim, modifier = Modifier.weight(1f)) } }
    }
}

/** Heart rate variability: the latest day against your own 30-day usual, and the daily line. */
@Composable
private fun HrvCard(h: app.openhealth.data.Hrv) {
    val pal = LocalPal.current
    val today = LocalDate.now()
    val usual = h.usual
    val day = when (h.latest.date) {
        today -> "today"
        today.minusDays(1) -> "yesterday"
        else -> h.latest.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
    }
    Column(Modifier.clip(RoundedCornerShape(16.dp)).background(pal.panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label("HEART RATE VARIABILITY")
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), modifier = Modifier.semantics(mergeDescendants = true) {}) {
            Stat("${Math.round(h.latest.ms)} ms", "average $day")
            usual?.let { Stat("${Math.round(it)} ms", "your usual (30 days)") }
        }
        if (usual != null) {
            val level = app.openhealth.data.hrvLevel(h.latest.ms, usual)
            Text(app.openhealth.data.hrvText(level), fontSize = 14.sp,
                color = if (level == app.openhealth.data.HrvLevel.BELOW) pal.warn else pal.text)
        } else Text("Your usual shows after a few more days of readings.", color = pal.dim, fontSize = 13.sp)
        if (h.days.size >= 2) {
            val lo = h.days.minOf { it.ms }; val hi = h.days.maxOf { it.ms }
            val span = (hi - lo).coerceAtLeast(5.0)
            val first = h.days.first().date; val n = java.time.temporal.ChronoUnit.DAYS.between(first, h.latest.date).coerceAtLeast(1)
            Canvas(Modifier.fillMaxWidth().height(48.dp).semantics { contentDescription = "Daily heart rate variability, last 30 days" }) {
                fun y(v: Double) = size.height * (1f - ((v - lo) / span).toFloat()) * 0.9f + size.height * 0.05f
                if (usual != null) drawLine(pal.text.copy(alpha = 0.4f), Offset(0f, y(usual)), Offset(size.width, y(usual)), strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
                val pts = h.days.map { Offset(size.width * java.time.temporal.ChronoUnit.DAYS.between(first, it.date) / n.toFloat(), y(it.ms)) }
                pts.zipWithNext { a, c -> drawLine(pal.accent, a, c, strokeWidth = 2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round) }
                drawCircle(pal.accent, 3.5.dp.toPx(), pts.last())
            }
        }
        Text("Daily average from ${h.source}, last 30 days. Higher than your usual tends to mean rested, lower can mean strain. A trend, not a diagnosis.",
            color = pal.dim, fontSize = 12.sp)
    }
}

@Composable
private fun Stat(value: String, label: String) {
    Column {
        Text(value, style = Numbers, fontSize = 24.sp)
        Text(label, fontSize = 12.sp, color = LocalPal.current.dim)
    }
}

/** The shown day's month as a calendar: filled days reached the goal, tinted days got part way. */
@Composable
private fun Month(history: List<DaySteps>, goal: Int, ym: YearMonth, today: LocalDate, onPick: (LocalDate) -> Unit) {
    val pal = LocalPal.current
    val by = remember(history) { history.associate { it.date to it.steps } }
    val cells = app.openhealth.data.monthGrid(ym)
    val tap = rememberTap()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row { java.time.DayOfWeek.entries.forEach { Text(it.getDisplayName(TextStyle.NARROW, Locale.getDefault()), fontSize = 12.sp, color = pal.dim,
            modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center) } }
        cells.chunked(7).forEach { week ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                (0 until 7).forEach { i ->
                    val d = week.getOrNull(i)
                    Box(Modifier.weight(1f).height(44.dp), contentAlignment = Alignment.Center) {
                        if (d != null) {
                            val steps = by[d] ?: 0
                            val future = d.isAfter(today)
                            val hit = steps >= goal
                            val bg = when { future -> pal.bg; hit -> pal.accent; steps > 0 -> pal.accent.copy(alpha = 0.12f + 0.4f * (steps.toFloat() / goal).coerceAtMost(1f)); else -> pal.panel }
                            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(bg)
                                .then(if (d == today) Modifier.background(pal.text.copy(alpha = 0.12f)) else Modifier)
                                .then(if (future) Modifier else Modifier.clickable(role = Role.Button) { tap(); onPick(d) })
                                .semantics(mergeDescendants = true) { contentDescription = "${d.dayOfMonth}: ${fmtInt(steps)} steps" },
                                contentAlignment = Alignment.Center) {
                                Text("${d.dayOfMonth}", fontSize = 14.sp,
                                    fontWeight = if (d == today) FontWeight.ExtraBold else FontWeight.Normal,
                                    color = when { future -> pal.dim.copy(alpha = 0.5f); hit -> pal.onAccent; else -> pal.text })
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A compact switch (lighter than the big Choices buttons). */
@Composable
private fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    val pal = LocalPal.current
    val tap = rememberTap()
    Row(Modifier.clip(RoundedCornerShape(12.dp)).background(pal.panel).padding(3.dp)) {
        options.forEach { (v, label) ->
            val sel = v == selected
            Box(Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(10.dp)).background(if (sel) pal.line else pal.panel)
                .clickable(role = Role.Tab) { tap(); onPick(v) }.semantics { contentDescription = label + if (sel) ", selected" else "" },
                contentAlignment = Alignment.Center) {
                Text(label, fontSize = 15.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, color = if (sel) pal.text else pal.dim)
            }
        }
    }
}

/** Latest weight with its 30-day change, body fat, and the last 90 days as a line. */
@Composable
private fun WeightCard(b: app.openhealth.data.Body, height: app.openhealth.data.Height?, pounds: Boolean, onEdit: () -> Unit) {
    val pal = LocalPal.current
    val now = Instant.now()
    val unit = if (pounds) "lb" else "kg"
    val change = app.openhealth.data.weightChange(b.series)
    val when_ = app.openhealth.data.fmtAgoLong(Duration.between(b.latest.at, now).seconds)
    Column(Modifier.clip(RoundedCornerShape(16.dp)).background(pal.panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label("WEIGHT")
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.Bottom,
            modifier = Modifier.semantics(mergeDescendants = true) {}) {
            Stat("${app.openhealth.data.fmtWeight(b.latest.kg, pounds)} $unit", "$when_ · ${b.source}")
            change?.let { Stat(app.openhealth.data.fmtWeightChange(it, pounds), "in 30 days") }
            b.fatPercent?.let { Stat("%.1f%%".format(it), "body fat") }
        }
        if (height != null) {
            val v = app.openhealth.data.bmi(b.latest.kg, height.meters)
            Text("BMI %.1f · %s".format(v, app.openhealth.data.bmiRange(v)), color = pal.dim, fontSize = 13.sp)
        }
        val recent = b.series.filter { it.at.isAfter(now.minus(Duration.ofDays(90))) }.sortedBy { it.at }
        if (recent.size >= 2) {
            val lo = recent.minOf { it.kg }; val hi = recent.maxOf { it.kg }
            val span = (hi - lo).coerceAtLeast(1.0) // flat line for tiny changes, not a zoomed-in zigzag
            val t0 = recent.first().at.epochSecond; val t1 = recent.last().at.epochSecond.coerceAtLeast(t0 + 1)
            Canvas(Modifier.fillMaxWidth().height(48.dp).semantics { contentDescription = "Weight over the last 90 days" }) {
                val pts = recent.map { p ->
                    Offset(size.width * (p.at.epochSecond - t0) / (t1 - t0).toFloat(),
                        size.height * (1f - ((p.kg - lo) / span).toFloat()) * 0.9f + size.height * 0.05f)
                }
                pts.zipWithNext { a, c -> drawLine(pal.accent, a, c, strokeWidth = 2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round) }
                drawCircle(pal.accent, 3.5.dp.toPx(), pts.last())
            }
            Text("Last 90 days", fontSize = 11.sp, color = pal.dim)
        }
        PadButton(if (height == null) "Log weight · add height for BMI" else "Log weight", onEdit, Modifier.fillMaxWidth(), height = 44.dp)
    }
}

/** Which data types Health Connect has, who wrote the newest record and when: answers "is my watch syncing?". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DataCheckSheet(actions: Actions, samsungInstalled: Boolean, stopped: List<app.openhealth.data.Stopped>, onDismiss: () -> Unit) {
    val pal = LocalPal.current
    var reload by remember { mutableStateOf(0) }
    val list by produceState<List<app.openhealth.data.TypeStatus>?>(null, reload) { value = null; value = actions.inventory() ?: emptyList() }
    val now = Instant.now()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = pal.panel2, contentColor = pal.text) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("What's in Health Connect", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("The newest record of each kind in the last 30 days, and the app that saved it." +
                if (samsungInstalled) " When another app saved the newest, the line under it says whether Samsung Health saved any." else "",
                color = pal.dim, fontSize = 14.sp)
            val l = list
            when {
                l == null -> Hint("Checking…")
                l.isEmpty() -> { Hint("Couldn't read Health Connect."); PadButton("Try again", { reload++ }, Modifier.fillMaxWidth()) }
                else -> {
                    fun ago(t: Instant) = app.openhealth.data.fmtAgoLong(Duration.between(t, now).seconds.coerceAtLeast(0))
                    l.forEach { t ->
                        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(t.name, modifier = Modifier.weight(1f))
                                val (txt, col) = when {
                                    !t.allowed -> "Not allowed" to pal.dim
                                    t.newest == null -> "Nothing yet" to pal.warn
                                    else -> "${t.source} · ${ago(t.newest)}" to pal.text
                                }
                                Text(txt, color = col, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1.3f))
                            }
                            if (samsungInstalled && t.otherNewest) Text(
                                "Samsung Health: " + (t.samsung?.let { ago(it) } ?: "nothing in 30 days"),
                                color = pal.dim, fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End,
                                modifier = Modifier.fillMaxWidth())
                            stopped.filter { it.kind.label == t.name }.forEach {
                                Text("${it.source} stopped: nothing since ${shortDate(it.last)}", color = pal.warn, fontSize = 13.sp,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                    val watch = setOf("Heart rate", "Sleep", "Blood oxygen", "Weight", "Body fat")
                    if (l.any { it.allowed && it.newest == null && it.name in watch }) {
                        Text("Nothing yet means no app has shared that kind of data. Samsung Health only shares the kinds switched on for Health Connect: open Samsung Health, then Settings → Health Connect (or Connected services), and check what it shares.",
                            color = pal.dim, fontSize = 13.sp)
                        PadButton("Open Samsung Health", actions::openSamsung, Modifier.fillMaxWidth())
                    }
                    if (l.any { !it.allowed }) PadButton("Allow the rest", actions::connect, Modifier.fillMaxWidth())
                    Text("Resting heart rate and heart rate variability are often empty: Samsung Health doesn't share them. The heart card then shows the day's range, and the variability card appears only if another app shares it.",
                        color = pal.dim, fontSize = 13.sp)
                }
            }
        }
    }
}

private fun shortDate(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern("EEE, MMM d"))

/** An app that shared data regularly has gone quiet: what stopped, since when, what to check. */
@Composable
private fun StoppedCard(name: String, stops: List<app.openhealth.data.Stopped>, state: AppState, actions: Actions) {
    val pal = LocalPal.current
    val samsung = state.samsungInstalled && name == app.openhealth.data.sourceName(SAMSUNG)
    var showCheck by remember { mutableStateOf(false) }
    if (showCheck) DataCheckSheet(actions, state.samsungInstalled, state.stopped) { showCheck = false }
    Column(Modifier.clip(RoundedCornerShape(16.dp)).background(pal.panel2).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("$name stopped sharing ${app.openhealth.data.joinWords(stops.map { it.kind.inText })}", fontWeight = FontWeight.SemiBold, color = pal.warn)
        stops.forEach {
            Text("${it.kind.label}: nothing since ${shortDate(it.last)}. It used to come ${app.openhealth.data.rhythmText(it.everyDays)}.", fontSize = 14.sp)
        }
        Text((if (stops.all { it.byYou }) "If you've just taken a break, dismiss this. Otherwise: " else "") +
            if (samsung) "Open Samsung Health so it can sync, check that your watch is connected, and check that it's still allowed to share with Health Connect."
            else if (name == "This phone" || name == "Health Connect") "Check in Health Connect that it's still counting and allowed to save data."
            else "Open $name so it can sync, and check in Health Connect that it's still allowed to save data.",
            color = pal.dim, fontSize = 14.sp)
        if (samsung) PadButton("Open Samsung Health", actions::openSamsung, Modifier.fillMaxWidth())
        else PadButton("Open Health Connect", actions::openHealthConnect, Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PadButton("See all data", { showCheck = true }, Modifier.weight(1f), label = "See what's in Health Connect")
            PadButton("Dismiss", { actions.dismissStopped(stops) }, Modifier.weight(1f), label = "Dismiss this warning about $name")
        }
    }
}

/**
 * A week or month ([whole] days long when it's over) against the one before: steps and walks, or
 * sleep and weight for [health] (nothing at all when there's no data). Plain numbers, no verdicts; gaps say so instead of counting as a drop.
 */
@Composable
private fun Compared(span: app.openhealth.data.WeekSpan, whole: Int, unit: String, state: AppState, actions: Actions,
    health: Boolean = false, title: String = "COMPARED WITH THE ${unit.uppercase()} BEFORE") {
    val pal = LocalPal.current
    val s = state.settings
    val needsReads = s.shows(if (health) Card.SLEEP else Card.WORKOUTS)
    if (needsReads) LaunchedEffect(span, state.updatedAt) { actions.loadSpan(span) }
    val reads = state.spans[span]
    val waiting = needsReads && reads == null && span.days.isNotEmpty()
    val rows = remember(span, reads, state.history, state.body, s.miles, s.hidden, health) {
        // Cards that are turned off stay out of here too.
        val r = app.openhealth.data.WeekReads(reads?.walks.takeIf { !health && s.shows(Card.WORKOUTS) }, reads?.nights.takeIf { health && s.shows(Card.SLEEP) })
        val weights = state.body?.series.orEmpty().takeIf { health && s.shows(Card.WEIGHT) }.orEmpty()
        app.openhealth.data.weekRows(span, if (health) emptyList() else state.history, r, weights, s.miles, ZoneId.systemDefault())
    }
    if (health && (waiting || rows.isEmpty())) return
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(pal.panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Label(title)
        if (span.days.isEmpty()) { Hint("The first day of this $unit isn't over yet. Its numbers start tomorrow."); return@Column }
        if (span.days.size < whole) Text("The finished days so far, against the same days of the $unit before. Today counts once it's over.", color = pal.dim, fontSize = 13.sp)
        if (waiting) { Hint("Reading Health Connect…"); return@Column }
        if (rows.isEmpty()) Hint("No data for these days.")
        rows.forEach { r ->
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.label, Modifier.weight(1f).padding(end = 8.dp))
                    if (r.now != null) Text(r.now, style = Numbers, fontSize = 20.sp, maxLines = 1)
                    else Text(r.none, color = pal.dim, fontSize = 15.sp)
                }
                Row {
                    Text(if (r.before != null) "Before: ${r.before}" else if (r.none == "No data") "No data before" else "None recorded before",
                        Modifier.weight(1f).padding(end = 8.dp), color = pal.dim, fontSize = 13.sp)
                    if (r.change != null) Text(r.change, color = pal.dim, fontSize = 13.sp)
                }
                if (r.coverage != null) Text(r.coverage, color = pal.dim, fontSize = 12.sp)
            }
        }
    }
}

/** Today, when no weight is in Health Connect yet. */
@Composable
private fun ProfilePrompt(onEdit: () -> Unit) {
    val pal = LocalPal.current
    Column(Modifier.clip(RoundedCornerShape(16.dp)).background(pal.panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Add your height and weight", fontWeight = FontWeight.SemiBold)
        Text("Apps use them to work out calories and distance, and you'll see your weight trend and BMI here. Saved in Health Connect on this phone.",
            color = pal.dim, fontSize = 14.sp)
        PadButton("Add", onEdit, Modifier.fillMaxWidth(), bg = pal.accent, fg = pal.onAccent)
    }
}

/** Type in height and weight; saved to Health Connect (as entered by hand) for every app to use. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileSheet(state: AppState, actions: Actions, onDismiss: () -> Unit) {
    val pal = LocalPal.current
    val imperial = state.settings.miles
    val h = state.height?.meters
    val inchesNow = h?.let { Math.round(it / app.openhealth.data.M_PER_IN).toInt() }
    var ft by remember { mutableStateOf(inchesNow?.let { "${it / 12}" } ?: "") }
    var inch by remember { mutableStateOf(inchesNow?.let { "${it % 12}" } ?: "") }
    var cm by remember { mutableStateOf(h?.let { "${Math.round(it * 100)}" } ?: "") }
    val wNow = state.body?.latest?.kg?.let { app.openhealth.data.fmtWeight(it, imperial) } ?: ""
    var w by remember { mutableStateOf(wNow) }
    val newH = if (imperial) app.openhealth.data.parseHeightImperial(ft, inch) else app.openhealth.data.parseHeightCm(cm)
    val newW = app.openhealth.data.parseWeight(w, imperial)
    // Don't complain while the height is half typed (inches first, or feet not filled in yet).
    val heightTyped = if (imperial) ft.isNotBlank() else cm.length >= 3
    val hChanged = newH != null && (h == null || Math.abs(newH - h) > 0.004)
    val wChanged = newW != null && w.trim() != wNow
    val badH = heightTyped && newH == null
    val badW = w.isNotBlank() && newW == null
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = pal.panel2, contentColor = pal.text) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Height and weight", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Label("HEIGHT")
            if (imperial) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(ft, { ft = it.filter(Char::isDigit).take(1) }, "ft", Modifier.weight(1f), decimal = false)
                NumberField(inch, { inch = it.take(4) }, "in", Modifier.weight(1f))
            } else NumberField(cm, { cm = it.take(5) }, "cm", Modifier.fillMaxWidth())
            state.height?.let { Text("Now ${app.openhealth.data.fmtHeight(it.meters, imperial)}, from ${it.source}", color = pal.dim, fontSize = 13.sp) }
            if (badH) Text(if (imperial) "Enter feet and inches, like 5 and 10." else "Enter centimetres, like 178.", color = pal.warn, fontSize = 13.sp)
            Label("WEIGHT")
            NumberField(w, { w = it.take(6) }, if (imperial) "lb" else "kg", Modifier.fillMaxWidth())
            state.body?.let { Text("Last ${app.openhealth.data.fmtAgoLong(Duration.between(it.latest.at, Instant.now()).seconds)}, from ${it.source}. Saving adds today's reading.", color = pal.dim, fontSize = 13.sp) }
            if (badW) Text("That doesn't look like a weight.", color = pal.warn, fontSize = 13.sp)
            PadButton("Save", {
                actions.saveProfile(if (hChanged) newH else null, if (wChanged) newW else null); onDismiss()
            }, Modifier.fillMaxWidth(), bg = pal.accent, fg = pal.onAccent, enabled = (hChanged || wChanged) && !badH && !badW, height = 56.dp)
            Text("Saved in Health Connect on this phone, marked as entered by hand, so OpenPad, Samsung Health and your other apps can use them for calories and distance. Nothing leaves the phone.",
                color = pal.dim, fontSize = 13.sp)
        }
    }
}

/** Water: a glass per tap, "−" takes back the last one. */
@Composable
private fun WaterCard(i: app.openhealth.data.Intake?, editable: Boolean, imperial: Boolean, actions: Actions) {
    val pal = LocalPal.current
    val ml = i?.waterMl ?: 0.0
    Column(Modifier.clip(RoundedCornerShape(16.dp)).background(pal.panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Label("WATER")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(app.openhealth.data.fmtGlasses(ml, imperial), style = Numbers, fontSize = 22.sp)
                Text(app.openhealth.data.fmtVolume(ml, imperial), color = pal.dim, fontSize = 13.sp)
            }
            if (editable) {
                val last = i?.lastWater
                PadButton("−", { last?.let(actions::removeWater) }, Modifier.width(56.dp), bg = pal.line, enabled = last != null,
                    fontSize = 22.sp, label = "Take back the last glass")
                PadButton("+", { actions.addWater(app.openhealth.data.glassMl(imperial)) }, Modifier.width(56.dp),
                    bg = pal.accent, fg = pal.onAccent, fontSize = 22.sp, label = "Add a glass of water")
            }
        }
    }
}

/** Food: the day's calories and a list. */
@Composable
private fun FoodCard(i: app.openhealth.data.Intake?, editable: Boolean, actions: Actions) {
    val pal = LocalPal.current
    var adding by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<app.openhealth.data.FoodEntry?>(null) }
    val food = i?.food.orEmpty()
    val time = remember { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT) }
    Column(Modifier.clip(RoundedCornerShape(16.dp)).background(pal.panel).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Label("FOOD")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(i?.kcal?.let { "${fmtInt(Math.round(it))} kcal" } ?: "–", style = Numbers, fontSize = 22.sp)
                Text(when (food.size) { 0 -> "Nothing logged"; 1 -> "1 entry"; else -> "${food.size} entries" },
                    color = pal.dim, fontSize = 13.sp)
            }
            if (editable) PadButton("Add food", { adding = true }, bg = pal.line)
        }
        food.forEach { f ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { open = f }
                .padding(vertical = 6.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                Text(f.at.atZone(ZoneId.systemDefault()).format(time), color = pal.dim, fontSize = 13.sp, modifier = Modifier.width(72.dp))
                Text(f.label, modifier = Modifier.weight(1f).padding(end = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                f.kcal?.let { Text("${fmtInt(Math.round(it))} kcal", style = Numbers, fontSize = 15.sp) }
            }
        }
    }
    if (adding) AddFoodSheet(actions) { adding = false }
    open?.let { FoodSheet(it, editable, actions) { open = null } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddFoodSheet(actions: Actions, onDismiss: () -> Unit) {
    val pal = LocalPal.current
    var name by remember { mutableStateOf("") }
    var kcal by remember { mutableStateOf("") }
    var meal by remember { mutableStateOf(app.openhealth.data.defaultMeal(java.time.LocalTime.now())) }
    val k = app.openhealth.data.parseKcal(kcal)
    val badK = kcal.isNotBlank() && k == null
    val ok = (name.isNotBlank() || k != null) && !badK
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = pal.panel2, contentColor = pal.text) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Add food", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Label("WHAT")
            androidx.compose.material3.OutlinedTextField(
                value = name, onValueChange = { name = it.take(60) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("Oatmeal, coffee, a sandwich…", color = pal.dim) },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
                colors = fieldColors(), shape = RoundedCornerShape(14.dp),
            )
            Label("CALORIES (IF YOU KNOW THEM)")
            NumberField(kcal, { kcal = it.take(6) }, "kcal", Modifier.fillMaxWidth())
            if (badK) Text("Enter calories from 1 to 5,000.", color = pal.warn, fontSize = 13.sp)
            Label("MEAL")
            Segmented(app.openhealth.data.MEALS.map { it to app.openhealth.data.mealName(it)!! }, meal) { meal = it }
            PadButton("Save", { actions.addFood(name.trim().ifEmpty { null }, k, meal); onDismiss() },
                Modifier.fillMaxWidth(), bg = pal.accent, fg = pal.onAccent, enabled = ok, height = 56.dp)
            Text("Saved in Health Connect on this phone, marked as entered by hand. Nothing leaves the phone.", color = pal.dim, fontSize = 13.sp)
        }
    }
}

/** One food entry; OpenHealth's own entries can be deleted (today), other apps' are changed in that app. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FoodSheet(f: app.openhealth.data.FoodEntry, editable: Boolean, actions: Actions, onDismiss: () -> Unit) {
    val pal = LocalPal.current
    val zone = ZoneId.systemDefault()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = pal.panel2, contentColor = pal.text) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(f.label, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(listOfNotNull(f.at.atZone(zone).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)),
                app.openhealth.data.mealName(f.meal)?.takeIf { it != f.label },
                f.kcal?.let { "${fmtInt(Math.round(it))} kcal" }, f.source).joinToString(" · "), color = pal.dim, fontSize = 14.sp)
            when {
                f.mine && editable -> PadButton("Delete", { actions.removeFood(f); onDismiss() }, Modifier.fillMaxWidth(), bg = pal.stop, fg = pal.text)
                !f.mine -> Hint("Saved by ${f.source}: change or remove it there.")
            }
        }
    }
}

@Composable
private fun fieldColors() = LocalPal.current.let { pal ->
    androidx.compose.material3.OutlinedTextFieldDefaults.colors(
        focusedBorderColor = pal.accent, unfocusedBorderColor = pal.line, cursorColor = pal.accent,
        focusedTextColor = pal.text, unfocusedTextColor = pal.text)
}

@Composable
private fun NumberField(value: String, onChange: (String) -> Unit, unit: String, modifier: Modifier, decimal: Boolean = true) {
    val pal = LocalPal.current
    androidx.compose.material3.OutlinedTextField(
        value = value, onValueChange = onChange, modifier = modifier, singleLine = true,
        textStyle = Numbers.copy(fontSize = 22.sp, color = pal.text),
        suffix = { Text(unit, color = pal.dim) },
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = if (decimal) androidx.compose.ui.text.input.KeyboardType.Decimal else androidx.compose.ui.text.input.KeyboardType.Number),
        colors = fieldColors(),
        shape = RoundedCornerShape(14.dp),
    )
}
