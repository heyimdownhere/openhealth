// Two sections: Workouts (steps and workouts by day, week or month) and Health (HealthPage.kt).
// Swipe sideways (or use the arrows) for earlier ones; tap a day in Week or Month to open it;
// pull down to refresh.
package app.openhealth.ui

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.openhealth.Access
import app.openhealth.Actions
import app.openhealth.AppState
import app.openhealth.HISTORY_DAYS
import app.openhealth.Settings
import app.openhealth.data.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

private fun dayName(d: DayOfWeek, style: TextStyle = TextStyle.FULL): String = d.getDisplayName(style, Locale.getDefault())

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
    when (access) {
        Access.Loading, Access.Ready -> Hint("Reading Health Connect…")
        Access.Unavailable -> Hint("Health Connect isn't available on this phone. On Android 13, install Health Connect from the Play Store.")
        Access.Needed -> {
            Text("Connect to Health Connect", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Hint("OpenHealth reads your steps, distance, calories and workouts from Health Connect, where Samsung Health (phone and Galaxy Watch) and OpenPad save them. It saves only what you type in (height, weight, water and food), plus your phone's own steps if you turn that on in Settings, and nothing leaves this phone.")
            PadButton("Allow access", actions::connect, Modifier.fillMaxWidth(), primary = true, height = 56.dp)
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
        append(mediumDate(date))
        updatedAt?.let { append(" · Updated ${fmtAgo(Duration.between(it, now).seconds)}") }
    }
    Header(title, subtitle, onPrev, onNext, "day")
}

@Composable
private fun Header(title: String, subtitle: String, onPrev: (() -> Unit)?, onNext: (() -> Unit)?, unit: String, onSettings: (() -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        if (onPrev != null) IconText("‹", "Previous $unit", onPrev)
        Column(Modifier.weight(1f).padding(horizontal = if (onPrev != null) 4.dp else 8.dp)) {
            Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Note(subtitle, oneLine = true)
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
    var picked by rememberSaveable { mutableStateOf(Tab.DAY) }
    var section by rememberSaveable { mutableStateOf(Section.WORKOUTS) }
    val health = section == Section.HEALTH
    val tab = if (health) Tab.DAY else picked // Health goes day by day
    val days = rememberPagerState(initialPage = HISTORY_DAYS - 1) { HISTORY_DAYS }
    val weeks = rememberPagerState(initialPage = WEEKS - 1) { WEEKS }
    val months = rememberPagerState(initialPage = MONTHS - 1) { MONTHS }
    val pager = when (tab) { Tab.WEEK -> weeks; Tab.MONTH -> months; else -> days }
    fun back(p: PagerState, page: Int) = (p.pageCount - 1 - page).toLong()
    fun dateOf(page: Int): LocalDate = today.minusDays(back(days, page))
    fun mondayOf(page: Int): LocalDate = mondayOf(today).minusWeeks(back(weeks, page))
    fun monthOf(page: Int): YearMonth = YearMonth.from(today).minusMonths(back(months, page))
    fun open(date: LocalDate) {
        picked = Tab.DAY
        scope.launch { days.scrollToPage((days.pageCount - 1 - ChronoUnit.DAYS.between(date, today)).toInt().coerceIn(0, days.pageCount - 1)) }
    }
    BackHandler(enabled = health || tab != Tab.DAY) { if (health) section = Section.WORKOUTS else picked = Tab.DAY }
    // Once the day the pager settled on is in, read the day before it too, so swiping back is instant.
    LaunchedEffect(days.settledPage) {
        val page = days.settledPage
        if (page == 0) return@LaunchedEffect
        val date = dateOf(page)
        snapshotFlow { state.days[date] != null }.first { it }
        actions.loadDay(date.minusDays(1))
    }

    val n = back(pager, pager.currentPage)
    val unit = tab.label.lowercase()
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
            val title = when (n) { 0L -> "Today"; 1L -> "Yesterday"; else -> dayName(d.dayOfWeek) }
            DayHeader(title, d, if (n == 0L) state.updatedAt else null, prev, next)
        }
    }
    val backTo = "Back to ${if (tab == Tab.DAY) "today" else "this $unit"} ›"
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
                primary = true, radius = 26.dp)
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
        daysFrom(monday, 7).map { DaySteps(it, by[it] ?: 0) }
    }
    PeriodSteps(week, state, today)
    Week(week, goal, today, open)
    if (!today.isBefore(monday) && !today.isAfter(monday.plusDays(6))) {
        val st = streak(state.history, goal, today)
        if (st > 1) Note("Goal reached $st days in a row", size = 14.sp)
    }
    Compared(weekSpan(monday, today), 7, "week", state, actions)
}

/** One month: its steps, a calendar shaded by steps, and the month against the one before. */
@Composable
private fun MonthPage(month: YearMonth, today: LocalDate, compare: Boolean, state: AppState, actions: Actions, open: (LocalDate) -> Unit) {
    if (state.history.isEmpty()) return Hint("Reading Health Connect…")
    val goal = state.settings.goal
    PeriodSteps(remember(state.history, month) { state.history.filter { YearMonth.from(it.date) == month } }, state, today)
    Month(state.history, goal, month, today, open)
    // The oldest month has nothing before it to compare with.
    if (compare) Compared(monthSpan(month, today), month.lengthOfMonth(), "month", state, actions)
}

/** The total steps of a week or month, and how often the goal was reached. */
@Composable
private fun PeriodSteps(days: List<DaySteps>, state: AppState, today: LocalDate) {
    val goal = state.settings.goal
    val past = days.filter { !it.date.isAfter(today) }
    val total = past.sumOf { it.steps }
    Column(Modifier.merged(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Label("STEPS")
        Row(verticalAlignment = Alignment.Bottom) {
            Text(fmtInt(total), style = Numbers, fontSize = 44.sp, lineHeight = 48.sp, maxLines = 1)
            Text(fmtStepsDistance(total, state.height?.meters, state.settings.miles), fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(start = 12.dp, bottom = 6.dp))
        }
        Note("Goal reached on ${past.count { it.steps >= goal }} of ${past.size} ${if (past.size == 1) "day" else "days"}", size = 14.sp)
    }
}

val Kind.workout get() = this == Kind.STEPS || this == Kind.WORKOUTS

/** Stops to warn about: not dismissed, and not of a card that's turned off. */
@Composable
fun warnings(state: AppState): List<Stopped> {
    val s = state.settings
    return if (!s.shows(Card.STOPPED)) emptyList() else remember(state.stopped, state.dismissedStops, s.hidden) {
        state.stopped.filter { it.kind.shownWith(s.hidden) && it.key !in state.dismissedStops }
    }
}

@Composable
fun StoppedCards(l: List<Stopped>, state: AppState, actions: Actions) =
    toWarn(l, emptySet()).forEach { (name, stops) -> StoppedCard(name, stops, state, actions) }

/** One day's steps, where they came from, and its workouts. */
@Composable
private fun DayContent(v: DayView, isToday: Boolean, state: AppState, actions: Actions) {
    val s = state.settings
    val d = v.day
    val warn = if (isToday) warnings(state).filter { it.kind.workout } else emptyList()
    // The stopped card says the same and more when Samsung Health's steps have been gone for days.
    val samsungStopped = warn.any { it.source == sourceName(SAMSUNG_HEALTH) && it.kind == Kind.STEPS }
    if (isToday && state.samsungInstalled && !samsungStopped && d.sources.none { it.pkg == SAMSUNG_HEALTH })
        PromptCard("Samsung Health hasn't shared steps today", "Your watch steps reach OpenHealth through Samsung Health. Opening it usually makes it sync.",
            "Open Samsung Health", actions::openSamsung, warn = true)
    StepsCard(d, s.goal, fmtStepsDistance(d.steps, state.height?.meters, s.miles))
    Sources(d, actions)
    StoppedCards(warn, state, actions)
    // Same height for all three tiles, whichever has the extra line.
    if (s.shows(Card.ACTIVITY)) Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tile("DISTANCE", fmtDistance(d.meters, s.miles), distanceUnit(s.miles), "recorded", Modifier.weight(1f))
        Tile("ACTIVE CAL", d.activeKcal?.let { fmtInt(Math.round(it)) } ?: "–", "kcal",
            d.totalKcal?.let { "${fmtInt(Math.round(it))} total" }, Modifier.weight(1f))
        Tile("WORKOUTS", fmtMinutes(d.workoutMinutes ?: 0), null, null, Modifier.weight(1f))
    }
    if (s.shows(Card.WORKOUTS)) Workouts(v.workouts, s, actions)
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
        Bar(d.steps.toFloat() / goal, 12.dp)
    }
}

/** Where the day's steps came from, and how many were counted by two sources but kept once. */
@Composable
private fun Sources(d: DayData, actions: Actions) {
    val pal = LocalPal.current
    if (d.sources.isEmpty()) return Hint("No steps in Health Connect for this day.")
    Panel(gap = 10.dp) {
        Label("SOURCES")
        val max = d.sources.maxOf { it.steps }.coerceAtLeast(1)
        d.sources.forEach { src ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.merged()) {
                Row {
                    Text(src.name, modifier = Modifier.weight(1f).padding(end = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(fmtInt(src.steps), style = Numbers, fontSize = 15.sp)
                }
                Bar(src.steps.toFloat() / max, 6.dp)
            }
        }
        val lost = leftOut(d.steps, d.sources)
        if (lost != null) {
            val (src, n) = lost
            val others = d.sources.filter { it.pkg != src.pkg }.joinToString(" and ") { it.name }
            Text("About ${fmtInt(n)} of ${src.name}'s steps aren't in the total", fontWeight = FontWeight.SemiBold, color = pal.warn)
            Note("When two apps record the same minutes, Health Connect keeps only the one higher in its priority list, even if it counted fewer steps. " +
                "$others ${if (d.sources.size > 2) "are" else "is"} above ${src.name} there. Move ${src.name} to the top: " +
                "Health Connect → Data and access → Steps → Data sources and priority.")
            PadButton("Open Health Connect", actions::openHealthConnect, Modifier.fillMaxWidth())
        } else if (d.overlap > 0) {
            Note("${fmtInt(d.overlap)} steps were recorded by more than one app for the same minutes; Health Connect counts those minutes once, from the app highest in its priority list.")
        }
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
                            contentDescription = "${dayName(d.date.dayOfWeek)}: ${fmtInt(d.steps)} steps"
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
                    Text(dayName(d.date.dayOfWeek, TextStyle.NARROW), fontSize = 13.sp,
                        color = if (sel) pal.text else pal.dim, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal)
                    Note(if (d.date.isAfter(today)) "" else short(d.steps), size = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun Workouts(list: List<Workout>, s: Settings, actions: Actions) {
    val pal = LocalPal.current
    var open by remember { mutableStateOf<Workout?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label("WORKOUTS")
        if (list.isEmpty()) Hint("No workouts this day.")
        list.forEach { w ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(pal.panel).clickable(role = Role.Button) { open = w }
                .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(w.name, fontWeight = FontWeight.SemiBold)
                    Note("${shortTime(w.start)} · ${w.source}")
                }
                Text(fmtMinutes(w.minutes), style = Numbers, fontSize = 17.sp)
                Text("  ›", color = pal.dim, fontSize = 20.sp)
            }
        }
    }
    open?.let { WorkoutSheet(it, s, actions) { open = null } }
}

@Composable
private fun WorkoutSheet(w: Workout, s: Settings, actions: Actions, onDismiss: () -> Unit) {
    var reading by remember(w) { mutableStateOf(true) }
    val stats by produceState<WorkoutStats?>(null, w) { value = actions.workoutStats(w); reading = false }
    Sheet(w.name, onDismiss, details = true) {
        val day = mediumDate(w.start.atZone(ZoneId.systemDefault()).toLocalDate())
        Note("$day · ${shortTime(w.start)} – ${shortTime(w.end)} · ${w.source}", size = 14.sp)
        val st = stats
        val unit = distanceUnit(s.miles)
        listOfNotNull(
            "Duration" to fmtMinutes(w.minutes),
            st?.meters?.let { "Distance" to "${fmtDistance(it, s.miles)} $unit" },
            st?.steps?.takeIf { it > 0 }?.let { "Steps" to fmtInt(it) },
            fmtPace(w.seconds, st?.meters, s.miles)?.let { "Average pace" to "$it /$unit" },
            st?.activeKcal?.let { "Active calories" to fmtKcal(it) },
            st?.totalKcal?.let { "Total calories" to fmtKcal(it) },
        ).forEach { (name, value) ->
            Row(Modifier.fillMaxWidth().merged()) {
                Text(name, color = LocalPal.current.dim, modifier = Modifier.weight(1f))
                Text(value, style = Numbers, fontSize = 17.sp)
            }
        }
        if (st == null) Hint(if (reading) "Reading details…" else "Couldn't read the details. Close this and tap the workout to try again.")
    }
}

/** The shown day's month as a calendar: filled days reached the goal, tinted days got part way. */
@Composable
private fun Month(history: List<DaySteps>, goal: Int, ym: YearMonth, today: LocalDate, onPick: (LocalDate) -> Unit) {
    val pal = LocalPal.current
    val by = remember(history) { history.associate { it.date to it.steps } }
    val tap = rememberTap()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row { DayOfWeek.entries.forEach { Note(dayName(it, TextStyle.NARROW), Modifier.weight(1f), size = 12.sp, align = TextAlign.Center) } }
        monthGrid(ym).chunked(7).forEach { week ->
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

/** An app that shared data regularly has gone quiet: what stopped, since when, what to check. */
@Composable
private fun StoppedCard(name: String, stops: List<Stopped>, state: AppState, actions: Actions) {
    val pal = LocalPal.current
    val samsung = state.samsungInstalled && name == sourceName(SAMSUNG_HEALTH)
    var showCheck by remember { mutableStateOf(false) }
    if (showCheck) DataCheckSheet(state, actions) { showCheck = false }
    Panel(bg = pal.panel2) {
        Text("$name stopped sharing ${joinWords(stops.map { it.kind.inText })}", fontWeight = FontWeight.SemiBold, color = pal.warn)
        stops.forEach {
            Text("${it.kind.label}: nothing since ${shortDate(it.last)}. It used to come ${rhythmText(it.everyDays)}.", fontSize = 14.sp)
        }
        Note((if (stops.all { it.byYou }) "If you've just taken a break, dismiss this. Otherwise: " else "") +
            if (samsung) "Open Samsung Health so it can sync, check that your watch is connected, and check that it's still allowed to share with Health Connect."
            else if (name == "This phone" || name == "Health Connect") "Check in Health Connect that it's still counting and allowed to save data."
            else "Open $name so it can sync, and check in Health Connect that it's still allowed to save data.",
            size = 14.sp)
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
fun Compared(span: WeekSpan, whole: Int, unit: String, state: AppState, actions: Actions,
    health: Boolean = false, title: String = "COMPARED WITH THE ${unit.uppercase()} BEFORE") {
    val s = state.settings
    val needsReads = s.shows(if (health) Card.SLEEP else Card.WORKOUTS)
    if (needsReads) LaunchedEffect(span, state.updatedAt) { actions.loadSpan(span) }
    val reads = state.spans[span]
    val waiting = needsReads && reads == null && span.days.isNotEmpty()
    val rows = remember(span, reads, state.history, state.body, s.miles, s.hidden, health) {
        // Cards that are turned off stay out of here too.
        val r = WeekReads(reads?.walks.takeIf { !health && s.shows(Card.WORKOUTS) }, reads?.nights.takeIf { health && s.shows(Card.SLEEP) })
        val weights = state.body?.series.orEmpty().takeIf { health && s.shows(Card.WEIGHT) }.orEmpty()
        weekRows(span, if (health) emptyList() else state.history, r, weights, s.miles, ZoneId.systemDefault())
    }
    if (health && (waiting || rows.isEmpty())) return
    Panel(Modifier.fillMaxWidth(), gap = 12.dp) {
        Label(title)
        if (span.days.isEmpty()) return@Panel Hint("The first day of this $unit isn't over yet. Its numbers start tomorrow.")
        if (span.days.size < whole) Note("The finished days so far, against the same days of the $unit before. Today counts once it's over.")
        if (waiting) return@Panel Hint("Reading Health Connect…")
        if (rows.isEmpty()) Hint("No data for these days.")
        rows.forEach { r ->
            Column(Modifier.fillMaxWidth().merged()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.label, Modifier.weight(1f).padding(end = 8.dp))
                    if (r.now != null) Text(r.now, style = Numbers, fontSize = 20.sp, maxLines = 1) else Hint(r.none)
                }
                Row {
                    Note(if (r.before != null) "Before: ${r.before}" else if (r.none == "No data") "No data before" else "None recorded before",
                        Modifier.weight(1f).padding(end = 8.dp))
                    if (r.change != null) Note(r.change)
                }
                if (r.coverage != null) Note(r.coverage, size = 12.sp)
            }
        }
    }
}
