package app.openhealth

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import app.openhealth.data.stepsCsv
import app.openhealth.log.AppLog
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.openhealth.data.DaySteps
import app.openhealth.data.FoodEntry
import app.openhealth.data.Intake
import app.openhealth.data.WaterEntry
import app.openhealth.data.DayView
import app.openhealth.data.HealthRepo
import app.openhealth.data.Prefs
import app.openhealth.data.ThemeChoice
import app.openhealth.data.Workout
import app.openhealth.data.WorkoutStats
import app.openhealth.ui.AppTheme
import app.openhealth.ui.HomeScreen
import app.openhealth.ui.palFor
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import android.os.SystemClock
import app.openhealth.data.PROFILE_MAX_AGE_MS
import app.openhealth.data.due
import app.openhealth.data.historyDaysToRead
import app.openhealth.data.mergeHistory
import java.time.Instant
import java.time.LocalDate

/** Whether the app can read Health Connect at all. */
sealed interface Access {
    data object Loading : Access
    data object Unavailable : Access
    data object Needed : Access
    data object Ready : Access
    data class Failed(val message: String) : Access
}

data class Settings(
    val goal: Int, val miles: Boolean, val theme: ThemeChoice,
    val reminderOn: Boolean = false, val reminderMinute: Int = app.openhealth.data.REMINDER_DEFAULT,
    /** Cards the user hid from the day screen. */
    val hidden: Set<app.openhealth.data.Card> = emptySet(),
    /** Own phone step counting (off by default). */
    val phoneSteps: Boolean = false,
) {
    fun shows(c: app.openhealth.data.Card) = c !in hidden
}

/** Everything the screen shows; the activity owns it, the UI only reads it. All of it is snapshot state. */
@androidx.compose.runtime.Stable
class AppState {
    var access by mutableStateOf<Access>(Access.Loading)
    var settings by mutableStateOf(Settings(0, true, ThemeChoice.AUTO))
    /** Daily steps for the last [HISTORY_DAYS] days, today last. */
    var history by mutableStateOf<List<DaySteps>>(emptyList())
    val days = mutableStateMapOf<LocalDate, DayView>()
    val failedDays = mutableStateMapOf<LocalDate, String>()
    var updatedAt by mutableStateOf<Instant?>(null)
    var refreshing by mutableStateOf(false)
    /** The user pulled to refresh (or tapped "Try again"): only then the spinner shows. */
    var pulling by mutableStateOf(false)
    /** Bumped when today's goal is first reached, to play the buzz once. */
    var celebrate by mutableIntStateOf(0)
    var samsungInstalled by mutableStateOf(false)
    /** Watch data (heart rate, sleep, blood oxygen) isn't allowed yet: offer it. */
    var watchMissing by mutableStateOf(false)
    /** Latest weight and body fat, when shared. */
    var body by mutableStateOf<app.openhealth.data.Body?>(null)
    /** Weight has been read once (until then neither the card nor the "add" prompt shows). */
    var bodyKnown by mutableStateOf(false)
    /** Latest height from Health Connect (any app, or typed in here). */
    var height by mutableStateOf<app.openhealth.data.Height?>(null)
    /** Heart rate variability trend, when a watch app shares it. */
    var hrv by mutableStateOf<app.openhealth.data.Hrv?>(null)
    /** Walks and nights for the weeks and months opened so far. */
    val spans = mutableStateMapOf<app.openhealth.data.WeekSpan, app.openhealth.data.WeekReads>()
    /** Apps that stopped sharing a kind of data, dismissed or not. */
    var stopped by mutableStateOf<List<app.openhealth.data.Stopped>>(emptyList())
    var dismissedStops by mutableStateOf<Set<String>>(emptySet())
    /** Notifications are allowed (else the reminder can't show). */
    var notifyAllowed by mutableStateOf(true)
    /** Own phone step counting: what Settings needs to show how it's going. */
    var phoneSteps by mutableStateOf(PhoneStepsStatus())
}

/** Own phone step counting, for Settings: can it work, and when it last read the sensor. */
data class PhoneStepsStatus(
    val hasSensor: Boolean = true,
    val motionAllowed: Boolean = true,
    /** Last step sensor reading (epoch ms), null before the first. */
    val lastReadAt: Long? = null,
    val problem: app.openhealth.data.PhoneStepsProblem? = null,
)

const val HISTORY_DAYS = 366

/**
 * What this process has read, so a refresh (or a new screen after a rotation) reads only what
 * may have changed. In memory only, like the rest of the app's state. Main thread only.
 */
private object Reads {
    var granted: Set<String>? = null
    var history: List<DaySteps> = emptyList()
    /** The day the whole year of steps was last read. */
    var historyOn: LocalDate? = null
    var body: app.openhealth.data.Body? = null
    var height: app.openhealth.data.Height? = null
    /** When weight and height were last read (elapsedRealtime), null = read them next time. */
    var profileAt: Long? = null
    var hrv: app.openhealth.data.HrvRead? = null
    /** Walks and nights per week or month, and when they were read. */
    val spans = mutableMapOf<app.openhealth.data.WeekSpan, Pair<app.openhealth.data.WeekReads, Long?>>()
    var stopped: List<app.openhealth.data.Stopped> = emptyList()
    var stoppedAt: Long? = null
    var stoppedOn: LocalDate? = null
}
/** Looking for apps that stopped sharing: a few times a day is plenty (sooner while a warning shows). */
private const val STOPPED_MAX_AGE_MS = 6 * 60 * 60_000L

private const val SAMSUNG = app.openhealth.data.SAMSUNG_HEALTH

class MainActivity : ComponentActivity() {
    private val repo by lazy { HealthRepo(this) }
    private val prefs by lazy { Prefs(this) }
    private val state = AppState()
    /** Cached day pages to read again when next shown. */
    private val stale = app.openhealth.data.StaleDays()

    private val log by lazy { AppLog(java.io.File(filesDir, "log.txt")) }

    private val askAccess = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { got ->
        log.add("hc.access", "granted" to got.size)
        stale.markAll(state.days.keys) // newly allowed data shows on each page as it's read again
        reload()
    }

    /** A save waiting for Health Connect permission: what it needs, and the save itself. */
    private var pendingWrite: Pair<Set<String>, suspend () -> Unit>? = null

    private val askWrite = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { got ->
        val p = pendingWrite; pendingWrite = null
        log.add("hc.writeaccess", "granted" to got.size)
        if (p != null) lifecycleScope.launch {
            if (checkGranted().containsAll(p.first)) p.second()
            else toast("Health Connect didn't allow saving")
        }
    }

    /** Run [save] now if Health Connect allows [need], else ask (for [ask]) first and run it once allowed. */
    private suspend fun withWrite(need: Set<String>, ask: Set<String>, save: suspend () -> Unit) {
        if (checkGranted().containsAll(need)) save()
        else { pendingWrite = need to save; askWrite.launch(ask + need) }
    }

    private suspend fun saveProfile(heightM: Double?, kg: Double?) {
        val need = buildSet {
            if (heightM != null) add(androidx.health.connect.client.permission.HealthPermission.getWritePermission(androidx.health.connect.client.records.HeightRecord::class))
            if (kg != null) add(androidx.health.connect.client.permission.HealthPermission.getWritePermission(androidx.health.connect.client.records.WeightRecord::class))
        }
        withWrite(need, HealthRepo.PROFILE + HealthRepo.BODY) { saveProfileNow(heightM, kg) }
    }

    private suspend fun saveProfileNow(heightM: Double?, kg: Double?) {
        runCatching {
            heightM?.let { repo.saveHeight(it) }
            kg?.let { repo.saveWeight(it) }
        }.onSuccess {
            log.add("hc.save", "height" to (heightM != null), "weight" to (kg != null))
            toast("Saved to Health Connect")
            Reads.profileAt = null
            reload()
        }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            log.add("hc.saveerror", "kind" to it.javaClass.simpleName); toast("Couldn't save")
        }
    }

    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        log.add("notify.access", "granted" to ok)
        state.notifyAllowed = Reminder.allowed(this)
    }

    private fun readSettings() = Settings(prefs.goal, prefs.miles, prefs.theme, prefs.reminderOn, prefs.reminderMinute, prefs.hidden, prefs.phoneStepsOn)

    private fun readPhoneSteps() {
        state.phoneSteps = PhoneStepsStatus(PhoneStepCounter.hasSensor(this), PhoneStepCounter.motionAllowed(this),
            prefs.counter?.at, prefs.phoneStepsProblem)
    }

    /** Turning phone step counting on: "Physical activity" first, then Health Connect's steps write permission. */
    private val askMotion = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        log.add("steps.motionaccess", "granted" to ok)
        readPhoneSteps()
        if (ok) lifecycleScope.launch { withWrite(HealthRepo.STEPS_WRITE, HealthRepo.STEPS_WRITE) { startPhoneSteps() } }
        else toast("Step counting needs the Physical activity permission")
    }

    private suspend fun startPhoneSteps() {
        prefs.phoneStepsOn = true
        log.add("steps.set", "on" to true)
        state.settings = readSettings()
        PhoneStepCounter.start(this)
        readPhoneSteps()
    }

    /** Read the phone's step counter now (when counting is on), so the day screen is current. */
    private suspend fun samplePhoneSteps() {
        if (!prefs.phoneStepsOn) return
        val saved = PhoneStepCounter.sample(this)
        log.add("steps.sample", "saved" to saved, "problem" to (prefs.phoneStepsProblem?.name ?: "none"))
        readPhoneSteps()
        if (saved) refreshDay(LocalDate.now())
    }

    /**
     * Change today's water or food log: [op] saves or deletes in Health Connect and returns how
     * the shown list changes, applied to the newest state so quick taps all count.
     */
    private fun editIntake(event: String, need: Set<String>, op: suspend () -> (Intake) -> Intake) {
        lifecycleScope.launch {
            withWrite(need, HealthRepo.LOG) {
                runCatching { op() }
                    .onSuccess { change ->
                        log.add("intake.$event")
                        val date = LocalDate.now()
                        val v = state.days[date]
                        val i = v?.intake
                        if (v != null && i != null) state.days[date] = v.copy(intake = change(i)) else refreshDay(date)
                    }
                    .onFailure {
                        if (it is kotlinx.coroutines.CancellationException) throw it
                        log.add("intake.error", "kind" to it.javaClass.simpleName); toast("Couldn't save")
                    }
            }
        }
    }

    private val saveCsv = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@registerForActivityResult
        val rows = state.history.size
        runCatching { contentResolver.openOutputStream(uri)!!.use { it.write(stepsCsv(state.history).toByteArray()) } }
            .onSuccess { log.add("export.csv", "rows" to rows); toast("Saved $rows days") }
            .onFailure { log.add("export.error", "kind" to it.javaClass.simpleName); toast("Couldn't save the file") }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        state.settings = readSettings()
        state.dismissedStops = prefs.dismissedStops
        state.notifyAllowed = Reminder.allowed(this)
        Reminder.schedule(this) // keeps the alarm set even if Android dropped it
        PhoneStepCounter.schedule(this)
        readPhoneSteps()
        log.add("app.start", "v" to BuildConfig.VERSION_NAME, "sdk" to android.os.Build.VERSION.SDK_INT)
        setContent {
            AppTheme(palFor(state.settings.theme)) {
                HomeScreen(state, object : Actions {
                    override fun connect() = askAccess.launch(repo.permissions())
                    override fun refresh() { state.pulling = true; reload(force = true) }
                    override suspend fun loadDay(date: LocalDate) = this@MainActivity.loadDay(date)
                    override suspend fun loadSpan(span: app.openhealth.data.WeekSpan) = this@MainActivity.loadSpan(span)
                    override suspend fun inventory(): List<app.openhealth.data.TypeStatus>? = runCatching { repo.inventory() }
                        .onSuccess { l -> log.add("hc.check", "allowed" to l.count { it.allowed }, "withData" to l.count { it.newest != null },
                            "empty" to l.filter { it.allowed && it.newest == null }.joinToString("/") { it.name.replace(" ", "") },
                            // Which kinds Samsung Health shared in 30 days (names only): "is it writing heart rate / sleep?"
                            "samsung" to l.filter { it.samsung != null }.joinToString("/") { it.name.replace(" ", "") }) }
                        .onFailure { log.add("hc.checkerror", "kind" to it.javaClass.simpleName) }
                        .getOrNull()
                    override suspend fun workoutStats(w: Workout): WorkoutStats? = runCatching { repo.workoutStats(w) }.getOrNull()
                    override fun openSamsung() {
                        packageManager.getLaunchIntentForPackage(SAMSUNG)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }
                    override fun saveProfile(heightM: Double?, kg: Double?) {
                        lifecycleScope.launch { this@MainActivity.saveProfile(heightM, kg) }
                    }
                    override fun openHealthConnect() {
                        log.add("hc.openpriority")
                        val i = androidx.health.connect.client.HealthConnectClient.getHealthConnectManageDataIntent(this@MainActivity)
                        runCatching { startActivity(i) }.onFailure { toast("Couldn't open Health Connect") }
                    }
                    override fun addWater(ml: Double) = editIntake("water.add", HealthRepo.WATER_WRITE) {
                        val e = repo.saveWater(ml); { i -> i.copy(water = i.water + e) }
                    }
                    override fun removeWater(e: WaterEntry) = editIntake("water.remove", HealthRepo.WATER_WRITE) {
                        repo.deleteWater(e.id); { i -> i.copy(water = i.water.filter { it.id != e.id }) }
                    }
                    override fun addFood(name: String?, kcal: Double?, meal: Int) = editIntake("food.add", HealthRepo.FOOD_WRITE) {
                        val e = repo.saveFood(name, kcal, meal); { i -> i.copy(food = (i.food + e).sortedBy { it.at }) }
                    }
                    override fun removeFood(e: FoodEntry) = editIntake("food.remove", HealthRepo.FOOD_WRITE) {
                        repo.deleteFood(e.id); { i -> i.copy(food = i.food.filter { it.id != e.id }) }
                    }
                    override fun goalReached() = toast("Daily goal reached")
                    override fun exportCsv() = saveCsv.launch("openhealth-steps-${LocalDate.now()}.csv")
                    override fun logText(): String = log.text()
                    override fun clearLog() { log.clear(); toast("Log cleared") }
                    override fun setSettings(goal: Int, miles: Boolean, theme: ThemeChoice) {
                        prefs.goal = goal; prefs.miles = miles; prefs.theme = theme
                        state.settings = readSettings()
                        StepsWidget.refresh(this@MainActivity)
                    }
                    override fun setReminder(on: Boolean, minute: Int) {
                        if (on != prefs.reminderOn) log.add("reminder.set", "on" to on)
                        prefs.reminderOn = on; prefs.reminderMinute = minute
                        state.settings = readSettings()
                        Reminder.schedule(this@MainActivity)
                        if (on && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                            askNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                    override fun setPhoneSteps(on: Boolean) {
                        if (on == prefs.phoneStepsOn) return
                        if (!on) {
                            prefs.phoneStepsOn = false
                            log.add("steps.set", "on" to false)
                            PhoneStepCounter.stop(this@MainActivity)
                            state.settings = readSettings(); readPhoneSteps()
                        } else if (!PhoneStepCounter.motionAllowed(this@MainActivity)) {
                            askMotion.launch(android.Manifest.permission.ACTIVITY_RECOGNITION)
                        } else lifecycleScope.launch { withWrite(HealthRepo.STEPS_WRITE, HealthRepo.STEPS_WRITE) { startPhoneSteps() } }
                    }
                    override fun openAppSettings() {
                        val i = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null))
                        runCatching { startActivity(i) }.onFailure { toast("Couldn't open app settings") }
                    }
                    override fun setCardShown(card: app.openhealth.data.Card, shown: Boolean) {
                        prefs.hidden = if (shown) prefs.hidden - card else prefs.hidden + card
                        log.add("card.set", "card" to card.name, "shown" to shown)
                        state.settings = readSettings()
                        // Not read while hidden.
                        if (shown && card == app.openhealth.data.Card.STOPPED) reload()
                    }
                    override fun dismissStopped(stops: List<app.openhealth.data.Stopped>) {
                        val keep = app.openhealth.data.keepDismissed(prefs.dismissedStops, LocalDate.now()) + stops.map { it.key }
                        prefs.dismissedStops = keep; state.dismissedStops = keep
                        log.add("stopped.dismiss", "kinds" to stops.size)
                    }
                    override fun openNotificationSettings() {
                        val i = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
                        runCatching { startActivity(i) }.onFailure { toast("Couldn't open notification settings") }
                    }
                })
            }
        }
        // Health Connect allows reads only while the app is on screen: refresh on
        // every return to the app, and every 5 minutes while it stays open. A refresh is
        // light (today, the last week of steps, new HRV readings), so the count stays current.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    launch { samplePhoneSteps() }
                    load(); delay(5 * 60_000L)
                }
            }
        }
    }

    /** Refresh; [force] also reads weight and height again (a pull to refresh, a save). */
    private fun reload(force: Boolean = false) { lifecycleScope.launch { load(force) } }

    /** A refresh was asked for while one was running: run another when it ends. */
    private var again: Boolean? = null

    /** Health Connect permissions granted at the last check, passed to every read. */
    private var granted: Set<String> = emptySet()

    /** The current grants (kept for later reads); empty if they can't be read. */
    private suspend fun checkGranted(): Set<String> =
        runCatching { repo.granted() }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            .onSuccess { g ->
                // The widget skips its background read when that isn't allowed.
                val bg = androidx.health.connect.client.permission.HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in g
                if (prefs.backgroundRead != bg) prefs.backgroundRead = bg
            }
            .getOrDefault(emptySet()).also { if (it.isNotEmpty()) granted = it }

    /** Run an optional read; a failure is logged (its kind only, never a value). */
    private suspend fun <T> optional(event: String, read: suspend () -> T): Result<T> = runCatching { read() }
        .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; log.add(event, "kind" to it.javaClass.simpleName) }

    private suspend fun load(force: Boolean = false) {
        if (state.refreshing) { again = (again ?: false) || force; return }
        state.refreshing = true
        try {
            // Package manager lookups: off the main thread too.
            val (samsung, available) = withContext(Dispatchers.Default) {
                (packageManager.getLaunchIntentForPackage(SAMSUNG) != null) to repo.available
            }
            state.samsungInstalled = samsung
            state.notifyAllowed = Reminder.allowed(this)
            if (!available) { state.access = Access.Unavailable; return }
            val g = checkGranted()
            if (!g.containsAll(HealthRepo.CORE)) { state.access = Access.Needed; return }
            state.watchMissing = !g.containsAll(HealthRepo.WATCH + HealthRepo.BODY)
            // Different grants can mean different data: read everything again.
            if (Reads.granted != g) { Reads.granted = g; Reads.historyOn = null; Reads.profileAt = null; Reads.hrv = null; Reads.spans.clear(); state.spans.clear(); Reads.stoppedAt = null }
            // A pull reads the open week or month again too (it follows from updatedAt).
            if (force) Reads.spans.replaceAll { _, (r, _) -> r to null }
            // A new screen (after a rotation, say) starts from what this process already read.
            if (state.history.isEmpty()) state.history = Reads.history
            if (!state.bodyKnown && Reads.profileAt != null) { state.body = Reads.body; state.height = Reads.height; state.bodyKnown = true }
            if (state.hrv == null) state.hrv = Reads.hrv?.hrv
            if (state.stopped.isEmpty()) state.stopped = Reads.stopped
            // Show the day screen at once; today is read first, then the rest side by side.
            state.access = Access.Ready
            // Refresh today in place; other cached days are read again when next shown
            // (the page on screen follows from updatedAt), keeping the old page until then.
            stale.markAll(state.days.keys)
            refreshDay(LocalDate.now())
            state.updatedAt = Instant.now()
            val profile = force || due(Reads.profileAt, SystemClock.elapsedRealtime(), PROFILE_MAX_AGE_MS)
            coroutineScope {
                // The year of steps once a day; after that only the last week, merged in.
                launch {
                    val t0 = System.currentTimeMillis()
                    val day = LocalDate.now()
                    val n = historyDaysToRead(Reads.historyOn, day, HISTORY_DAYS)
                    optional("hc.historyerror") { repo.history(n) }.onSuccess { recent ->
                        val h = if (n == HISTORY_DAYS) recent else mergeHistory(Reads.history, recent, day, HISTORY_DAYS)
                        Reads.history = h; Reads.historyOn = day; state.history = h
                    }
                    log.add("hc.history", "ms" to System.currentTimeMillis() - t0, "days" to n)
                }
                // Weight and height: at launch, after a save or a pull, and at most hourly otherwise.
                if (profile) launch {
                    val at = SystemClock.elapsedRealtime()
                    val body = async { optional("hc.bodyerror") { repo.body(g) }.onSuccess { state.body = it; Reads.body = it } }
                    val height = async { optional("hc.heighterror") { repo.height(g) }.onSuccess { state.height = it; Reads.height = it } }
                    val ok = body.await().isSuccess
                    state.bodyKnown = true
                    if (height.await().isSuccess && ok) Reads.profileAt = at
                }
                // HRV: days that are over are kept; only newer readings are read.
                launch { optional("hc.hrverror") { repo.hrv(g, Reads.hrv) }.onSuccess { Reads.hrv = it; state.hrv = it?.hrv } }
            }
            // Last, and on its own: neither the screen nor the refresh spinner waits for it.
            if (stoppedJob?.isActive != true) stoppedJob = lifecycleScope.launch { readStopped(g, force) }
            if (profile) log.add("hc.body", "weight" to (state.body != null), "fat" to (state.body?.fatPercent != null), "height" to (state.height != null), "hrv" to (state.hrv != null))
            log.add("hc.load", "days" to state.days.size)
        } finally {
            state.refreshing = false
            val next = again; again = null
            // A pull during an automatic refresh keeps its spinner until its own refresh is done.
            if (next != null && currentCoroutineContext().isActive) reload(next) else state.pulling = false
        }
    }

    /** Walks and nights for a week or month, when its tab shows it: finished days hardly change, so at most hourly. */
    private suspend fun loadSpan(span: app.openhealth.data.WeekSpan) {
        if (span.days.isEmpty()) return // nothing is over yet
        val known = Reads.spans[span]
        if (known != null && span !in state.spans) state.spans[span] = known.first
        val at = SystemClock.elapsedRealtime()
        if (known != null && !due(known.second, at, PROFILE_MAX_AGE_MS)) return
        optional("hc.spanerror") { repo.span(span, granted) }.onSuccess {
            Reads.spans[span] = it to at; state.spans[span] = it
            log.add("hc.span", "ms" to SystemClock.elapsedRealtime() - at, "days" to span.days.size)
        }.onFailure { if (span !in state.spans) state.spans[span] = app.openhealth.data.WeekReads(null, null) } // steps and weight still show
    }

    private var stoppedJob: kotlinx.coroutines.Job? = null

    /** Look for apps that stopped sharing; again on every refresh while one is listed, so it clears once data is back. */
    private suspend fun readStopped(g: Set<String>, force: Boolean) {
        if (!state.settings.shows(app.openhealth.data.Card.STOPPED)) return
        val day = LocalDate.now(); val at = SystemClock.elapsedRealtime()
        val showing = app.openhealth.data.toWarn(state.stopped, state.dismissedStops).isNotEmpty()
        if (!force && !showing && Reads.stoppedOn == day && !due(Reads.stoppedAt, at, STOPPED_MAX_AGE_MS)) return
        optional("hc.stoppederror") { repo.stoppedSources(g) }.onSuccess {
            Reads.stopped = it; Reads.stoppedAt = at; Reads.stoppedOn = day; state.stopped = it
            log.add("hc.stopped", "ms" to SystemClock.elapsedRealtime() - at, "kinds" to it.size)
        }
    }

    /** Day reads under way; a second caller waits for the same read. */
    private val inFlight = mutableMapOf<LocalDate, Deferred<Unit>>()

    /** Read a day that isn't cached yet or went stale; a stale page stays shown until the new one is in. */
    private suspend fun loadDay(date: LocalDate) {
        if (stale.needsRead(date, state.days.containsKey(date))) read(date)
    }

    /** Read a day again, keeping the shown page until the new one is in. */
    private suspend fun refreshDay(date: LocalDate) = read(date)

    private suspend fun read(date: LocalDate) {
        // In the activity's scope, so a page swiped away still finishes (and caches) its read.
        inFlight.getOrPut(date) {
            lifecycleScope.async(start = CoroutineStart.LAZY) { try { load1(date) } finally { inFlight.remove(date) } }
        }.await()
    }

    private suspend fun load1(date: LocalDate) {
        val t0 = System.currentTimeMillis()
        runCatching { repo.day(date, granted) }
            .also { r -> r.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it } }
            .also { log.add("hc.day", "ms" to System.currentTimeMillis() - t0, "vitalsMs" to repo.lastVitalsMs) }
            .onSuccess { v ->
                state.days[date] = v
                stale.read(date); state.failedDays.remove(date)
                if (date == LocalDate.now()) log.add("hc.vitals", "heart" to (v.vitals.heart != null), "sleep" to (v.vitals.sleep != null), "spo2" to (v.vitals.spo2 != null), "err" to (repo.lastVitalsError ?: "none"))
                if (date == LocalDate.now()) today(v)
            }
            .onFailure { log.add("hc.dayerror", "kind" to it.javaClass.simpleName); state.failedDays[date] = it.message ?: "Couldn't read this day" }
    }

    private fun today(v: DayView) {
        prefs.cacheSteps(v.day.steps)
        StepsWidget.refresh(this)
        val todayKey = LocalDate.now().toString()
        if (v.day.steps >= prefs.goal) Reminder.dismiss(this) // a "steps to go" note would be out of date
        if (v.day.steps >= prefs.goal && prefs.celebrated != todayKey) {
            prefs.celebrated = todayKey
            state.celebrate++
        }
    }
}

/** What the UI can ask the activity to do. */
interface Actions {
    fun connect()
    fun refresh()
    /** Read [date] if it isn't cached or went stale; the cached page stays shown meanwhile. */
    suspend fun loadDay(date: LocalDate)
    /** Read a week's or month's walks and nights (into [AppState.spans]) unless that was done lately. */
    suspend fun loadSpan(span: app.openhealth.data.WeekSpan)
    suspend fun workoutStats(w: Workout): WorkoutStats?
    /** What Health Connect holds per data type (null if it couldn't be read). */
    suspend fun inventory(): List<app.openhealth.data.TypeStatus>?
    fun openSamsung()
    /** Save height (metres) and/or weight (kg) to Health Connect; null = unchanged. */
    fun saveProfile(heightM: Double?, kg: Double?)
    /** Health Connect's data screen, where the steps priority list lives. */
    fun openHealthConnect()
    fun goalReached()
    /** Today's water and food log (saved in Health Connect). */
    fun addWater(ml: Double)
    fun removeWater(e: WaterEntry)
    fun addFood(name: String?, kcal: Double?, meal: Int)
    fun removeFood(e: FoodEntry)
    fun setSettings(goal: Int, miles: Boolean, theme: ThemeChoice)
    /** Evening reminder on/off and its time (minutes after midnight). */
    fun setReminder(on: Boolean, minute: Int)
    /** Android's notification settings for OpenHealth. */
    fun openNotificationSettings()
    /** Own phone step counting on/off (asks for Physical activity and Health Connect steps first). */
    fun setPhoneSteps(on: Boolean)
    /** Android's settings page for OpenHealth (to allow Physical activity again). */
    fun openAppSettings()
    /** Show or hide a card on the day screen. */
    fun setCardShown(card: app.openhealth.data.Card, shown: Boolean)
    /** Hide the warning for these stops for good (a new stop warns again). */
    fun dismissStopped(stops: List<app.openhealth.data.Stopped>)
    fun exportCsv()
    fun logText(): String
    fun clearLog()
}
