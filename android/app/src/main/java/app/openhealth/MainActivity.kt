package app.openhealth

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.openhealth.data.*
import app.openhealth.log.AppLog
import app.openhealth.ui.AppTheme
import app.openhealth.ui.HomeScreen
import app.openhealth.ui.palFor
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import android.provider.Settings as AndroidSettings

/** Whether the app can read Health Connect at all. */
enum class Access { Loading, Unavailable, Needed, Ready }

data class Settings(
    val goal: Int, val miles: Boolean, val theme: ThemeChoice,
    val reminderOn: Boolean = false, val reminderMinute: Int = REMINDER_DEFAULT,
    val hidden: Set<Card> = emptySet(),
    val phoneSteps: Boolean = false,
) {
    fun shows(c: Card) = c !in hidden
}

/** Everything the screen shows; the activity owns it, the UI only reads it. All of it is snapshot state. */
@Stable
class AppState {
    var access by mutableStateOf(Access.Loading)
    var settings by mutableStateOf(Settings(0, true, ThemeChoice.AUTO))
    /** Daily steps for the last [HISTORY_DAYS] days, today last. */
    var history by mutableStateOf<List<DaySteps>>(emptyList())
    val days = mutableStateMapOf<LocalDate, DayView>()
    val failedDays = mutableStateMapOf<LocalDate, String>()
    var updatedAt by mutableStateOf<Instant?>(null)
    /** The user pulled to refresh (or tapped "Try again"): only then the spinner shows. */
    var pulling by mutableStateOf(false)
    /** Bumped when today's goal is first reached, to play the buzz once. */
    var celebrate by mutableIntStateOf(0)
    var samsungInstalled by mutableStateOf(false)
    /** Some watch data (heart rate, sleep, blood oxygen, weight) isn't allowed yet: offer it. */
    var watchMissing by mutableStateOf(false)
    var body by mutableStateOf<Body?>(null)
    /** Weight has been read once (until then neither the card nor the "add" prompt shows). */
    var bodyKnown by mutableStateOf(false)
    var height by mutableStateOf<Height?>(null)
    var hrv by mutableStateOf<Hrv?>(null)
    /** Walks and nights for the weeks and months opened so far. */
    val spans = mutableStateMapOf<WeekSpan, WeekReads>()
    /** Apps that stopped sharing a kind of data, dismissed or not. */
    var stopped by mutableStateOf<List<Stopped>>(emptyList())
    var dismissedStops by mutableStateOf<Set<String>>(emptySet())
    /** Notifications are allowed (else the reminder can't show). */
    var notifyAllowed by mutableStateOf(true)
    var phoneSteps by mutableStateOf(PhoneStepsStatus())
}

/** Own phone step counting, for Settings: can it work, and when it last read the sensor (epoch ms). */
data class PhoneStepsStatus(
    val hasSensor: Boolean = true,
    val motionAllowed: Boolean = true,
    val lastReadAt: Long? = null,
    val problem: PhoneStepsProblem? = null,
)

const val HISTORY_DAYS = 366

/**
 * What this process has read, so a refresh (or a new screen after a rotation) reads only what
 * may have changed. In memory only, like the rest of the app's state. Main thread only.
 * The "At" times are elapsedRealtime; null = read it next time.
 */
private object Reads {
    var granted: Set<String>? = null
    var history: List<DaySteps> = emptyList()
    /** The day the whole year of steps was last read. */
    var historyOn: LocalDate? = null
    var body: Body? = null
    var height: Height? = null
    var profileAt: Long? = null
    var hrv: HrvRead? = null
    val spans = mutableMapOf<WeekSpan, Pair<WeekReads, Long?>>()
    var stopped: List<Stopped> = emptyList()
    var stoppedAt: Long? = null
    var stoppedOn: LocalDate? = null

    fun expire() {
        historyOn = null
        profileAt = null
        hrv = null
        spans.clear()
        stoppedAt = null
    }
}

/** Looking for apps that stopped sharing: a few times a day is plenty (sooner while a warning shows). */
private const val STOPPED_MAX_AGE_MS = 6 * 60 * 60_000L

class MainActivity : ComponentActivity(), Actions {
    private val repo by lazy { HealthRepo(this) }
    private val prefs by lazy { Prefs(this) }
    private val state = AppState()
    /** Cached day pages to read again when next shown. */
    private val stale = StaleDays()
    private val log by lazy { AppLog(File(filesDir, "log.txt")) }

    private val askAccess = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { got ->
        log.add("hc.access", "granted" to got.size)
        stale.markAll(state.days.keys) // newly allowed data shows on each page as it's read again
        reload()
    }

    /** A save waiting for Health Connect permission: what it needs, and the save itself. */
    private var pendingWrite: Pair<Set<String>, suspend () -> Unit>? = null

    private val askWrite = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { got ->
        val waiting = pendingWrite
        pendingWrite = null
        log.add("hc.writeaccess", "granted" to got.size)
        if (waiting != null) lifecycleScope.launch {
            val (need, save) = waiting
            if (checkGranted().containsAll(need)) save() else toast("Health Connect didn't allow saving")
        }
    }

    /** Run [save] now if Health Connect allows [need], else ask (for [ask] too) and run it once allowed. */
    private fun withWrite(need: Set<String>, ask: Set<String>, save: suspend () -> Unit) {
        lifecycleScope.launch {
            if (checkGranted().containsAll(need)) save()
            else {
                pendingWrite = need to save
                askWrite.launch(ask + need)
            }
        }
    }

    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        log.add("notify.access", "granted" to ok)
        state.notifyAllowed = Reminder.allowed(this)
    }

    /** Turning phone step counting on: "Physical activity" first, then Health Connect's steps write permission. */
    private val askMotion = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        log.add("steps.motionaccess", "granted" to ok)
        readPhoneSteps()
        if (ok) startPhoneSteps() else toast("Step counting needs the Physical activity permission")
    }

    private val saveCsv = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@registerForActivityResult
        val rows = state.history.size
        runCatching { contentResolver.openOutputStream(uri)!!.use { it.write(stepsCsv(state.history).toByteArray()) } }
            .onSuccess { log.add("export.csv", "rows" to rows); toast("Saved $rows days") }
            .onFailure { log.add("export.error", "kind" to it.javaClass.simpleName); toast("Couldn't save the file") }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun open(what: String, i: Intent) {
        runCatching { startActivity(i) }.onFailure { toast("Couldn't open $what") }
    }

    private fun readSettings() {
        state.settings = Settings(prefs.goal, prefs.miles, prefs.theme, prefs.reminderOn, prefs.reminderMinute, prefs.hidden, prefs.phoneStepsOn)
    }

    private fun readPhoneSteps() {
        state.phoneSteps = PhoneStepsStatus(PhoneStepCounter.hasSensor(this), PhoneStepCounter.motionAllowed(this),
            prefs.counter?.at, prefs.phoneStepsProblem)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        readSettings()
        state.dismissedStops = prefs.dismissedStops
        state.notifyAllowed = Reminder.allowed(this)
        Reminder.schedule(this) // keeps the alarm set even if Android dropped it
        PhoneStepCounter.schedule(this)
        readPhoneSteps()
        log.add("app.start", "v" to BuildConfig.VERSION_NAME, "sdk" to Build.VERSION.SDK_INT)
        setContent { AppTheme(palFor(state.settings.theme)) { HomeScreen(state, this) } }
        // Health Connect allows reads only while the app is on screen: refresh on
        // every return to the app, and every 5 minutes while it stays open. A refresh is
        // light (today, the last week of steps, new HRV readings), so the count stays current.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    launch { samplePhoneSteps() }
                    load()
                    delay(5 * 60_000L)
                }
            }
        }
    }

    override fun connect() = askAccess.launch(repo.permissions())

    override fun refresh() {
        state.pulling = true
        reload(force = true)
    }

    override suspend fun inventory(): List<TypeStatus>? = runCatching { repo.inventory() }
        .onSuccess { l ->
            fun names(which: (TypeStatus) -> Boolean) = l.filter(which).joinToString("/") { it.name.replace(" ", "") }
            log.add("hc.check", "allowed" to l.count { it.allowed }, "withData" to l.count { it.newest != null },
                "empty" to names { it.allowed && it.newest == null },
                // Which kinds Samsung Health shared in 30 days (names only): "is it writing heart rate / sleep?"
                "samsung" to names { it.samsung != null })
        }
        .onFailure { log.add("hc.checkerror", "kind" to it.javaClass.simpleName) }
        .getOrNull()

    override suspend fun workoutStats(w: Workout): WorkoutStats? = runCatching { repo.workoutStats(w) }.getOrNull()

    override fun openSamsung() {
        packageManager.getLaunchIntentForPackage(SAMSUNG_HEALTH)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    override fun openHealthConnect() {
        log.add("hc.openpriority")
        open("Health Connect", HealthConnectClient.getHealthConnectManageDataIntent(this))
    }

    override fun openAppSettings() =
        open("app settings", Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    override fun openNotificationSettings() = open("notification settings",
        Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, packageName))

    override fun saveProfile(heightM: Double?, kg: Double?) {
        val need = setOfNotNull(heightM?.let { canWrite(HeightRecord::class) }, kg?.let { canWrite(WeightRecord::class) })
        withWrite(need, HealthRepo.PROFILE + HealthRepo.BODY) {
            optional("hc.saveerror") {
                heightM?.let { repo.saveHeight(it) }
                kg?.let { repo.saveWeight(it) }
            }.onSuccess {
                log.add("hc.save", "height" to (heightM != null), "weight" to (kg != null))
                toast("Saved to Health Connect")
                Reads.profileAt = null
                reload()
            }.onFailure { toast("Couldn't save") }
        }
    }

    /**
     * Change today's water or food log: [op] saves or deletes in Health Connect and returns how
     * the shown list changes, applied to the newest state so quick taps all count.
     */
    private fun editIntake(event: String, need: Set<String>, op: suspend () -> (Intake) -> Intake) = withWrite(need, HealthRepo.LOG) {
        optional("intake.error") { op() }.onSuccess { change ->
            log.add("intake.$event")
            val date = LocalDate.now()
            val v = state.days[date]
            val i = v?.intake
            if (v != null && i != null) state.days[date] = v.copy(intake = change(i)) else refreshDay(date)
        }.onFailure { toast("Couldn't save") }
    }

    override fun addWater(ml: Double) = editIntake("water.add", HealthRepo.WATER_WRITE) {
        val e = repo.saveWater(ml)
        return@editIntake { it.copy(water = it.water + e) }
    }

    override fun removeWater(e: WaterEntry) = editIntake("water.remove", HealthRepo.WATER_WRITE) {
        repo.deleteWater(e.id)
        return@editIntake { i -> i.copy(water = i.water.filter { it.id != e.id }) }
    }

    override fun addFood(name: String?, kcal: Double?, meal: Int) = editIntake("food.add", HealthRepo.FOOD_WRITE) {
        val e = repo.saveFood(name, kcal, meal)
        return@editIntake { i -> i.copy(food = (i.food + e).sortedBy { it.at }) }
    }

    override fun removeFood(e: FoodEntry) = editIntake("food.remove", HealthRepo.FOOD_WRITE) {
        repo.deleteFood(e.id)
        return@editIntake { i -> i.copy(food = i.food.filter { it.id != e.id }) }
    }

    override fun goalReached() = toast("Daily goal reached")

    override fun exportCsv() = saveCsv.launch("openhealth-steps-${LocalDate.now()}.csv")

    override fun logText(): String = log.text()

    override fun clearLog() {
        log.clear()
        toast("Log cleared")
    }

    override fun setSettings(goal: Int, miles: Boolean, theme: ThemeChoice) {
        prefs.goal = goal
        prefs.miles = miles
        prefs.theme = theme
        readSettings()
        StepsWidget.refresh(this)
    }

    override fun setReminder(on: Boolean, minute: Int) {
        if (on != prefs.reminderOn) log.add("reminder.set", "on" to on)
        prefs.reminderOn = on
        prefs.reminderMinute = minute
        readSettings()
        Reminder.schedule(this)
        if (on && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun setPhoneSteps(on: Boolean) {
        when {
            on == prefs.phoneStepsOn -> return
            !on -> {
                savePhoneStepsOn(false)
                PhoneStepCounter.reset(this)
                readPhoneSteps()
            }
            !PhoneStepCounter.motionAllowed(this) -> askMotion.launch(Manifest.permission.ACTIVITY_RECOGNITION)
            else -> startPhoneSteps()
        }
    }

    private fun startPhoneSteps() = withWrite(HealthRepo.STEPS_WRITE, HealthRepo.STEPS_WRITE) {
        savePhoneStepsOn(true)
        PhoneStepCounter.start(this)
        readPhoneSteps()
    }

    private fun savePhoneStepsOn(on: Boolean) {
        prefs.phoneStepsOn = on
        log.add("steps.set", "on" to on)
        readSettings()
    }

    /** Read the phone's step counter now (when counting is on), so the day screen is current. */
    private suspend fun samplePhoneSteps() {
        if (!prefs.phoneStepsOn) return
        val saved = PhoneStepCounter.sample(this)
        log.add("steps.sample", "saved" to saved, "problem" to (prefs.phoneStepsProblem?.name ?: "none"))
        readPhoneSteps()
        if (saved) refreshDay(LocalDate.now())
    }

    override fun setCardShown(card: Card, shown: Boolean) {
        prefs.hidden = if (shown) prefs.hidden - card else prefs.hidden + card
        log.add("card.set", "card" to card.name, "shown" to shown)
        readSettings()
        if (shown && card == Card.STOPPED) reload() // not read while hidden
    }

    override fun dismissStopped(stops: List<Stopped>) {
        prefs.dismissedStops = keepDismissed(prefs.dismissedStops, LocalDate.now()) + stops.map { it.key }
        state.dismissedStops = prefs.dismissedStops
        log.add("stopped.dismiss", "kinds" to stops.size)
    }

    /** Refresh; [force] also reads weight and height again (a pull to refresh, a save). */
    private fun reload(force: Boolean = false) { lifecycleScope.launch { load(force) } }

    private var refreshing = false
    /** A refresh was asked for while one was running: run another when it ends. */
    private var again: Boolean? = null

    /** Health Connect permissions granted at the last check, passed to every read. */
    private var granted: Set<String> = emptySet()

    /** The current grants (kept for later reads); empty if they can't be read. */
    private suspend fun checkGranted(): Set<String> {
        val g = attempt { repo.granted() }.getOrNull() ?: return emptySet()
        // The widget skips its background read when that isn't allowed.
        val background = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in g
        if (prefs.backgroundRead != background) prefs.backgroundRead = background
        if (g.isNotEmpty()) granted = g
        return g
    }

    /** Try a read or a save; a failure is logged (its kind only, never a value). */
    private suspend fun <T> optional(event: String, op: suspend () -> T): Result<T> =
        attempt { op() }.onFailure { log.add(event, "kind" to it.javaClass.simpleName) }

    private suspend fun load(force: Boolean = false) {
        if (refreshing) { again = (again ?: false) || force; return }
        refreshing = true
        try {
            // Package manager lookups: off the main thread too.
            val (samsung, available) = withContext(Dispatchers.Default) {
                (packageManager.getLaunchIntentForPackage(SAMSUNG_HEALTH) != null) to repo.available
            }
            state.samsungInstalled = samsung
            state.notifyAllowed = Reminder.allowed(this)
            if (!available) { state.access = Access.Unavailable; return }
            val g = checkGranted()
            if (!g.containsAll(HealthRepo.CORE)) { state.access = Access.Needed; return }
            state.watchMissing = !g.containsAll(HealthRepo.WATCH + HealthRepo.BODY)
            // Different grants can mean different data: read everything again.
            if (Reads.granted != g) {
                Reads.granted = g
                Reads.expire()
                state.spans.clear()
            }
            // A pull reads the open week or month again too (it follows from updatedAt).
            if (force) Reads.spans.replaceAll { _, (r, _) -> r to null }
            // A new screen (after a rotation, say) starts from what this process already read.
            if (state.history.isEmpty()) state.history = Reads.history
            if (!state.bodyKnown && Reads.profileAt != null) {
                state.body = Reads.body
                state.height = Reads.height
                state.bodyKnown = true
            }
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
                        Reads.history = h
                        Reads.historyOn = day
                        state.history = h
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
            if (profile) log.add("hc.body", "weight" to (state.body != null), "fat" to (state.body?.fatPercent != null),
                "height" to (state.height != null), "hrv" to (state.hrv != null))
            log.add("hc.load", "days" to state.days.size)
        } finally {
            refreshing = false
            val next = again
            again = null
            // A pull during an automatic refresh keeps its spinner until its own refresh is done.
            if (next != null && currentCoroutineContext().isActive) reload(next) else state.pulling = false
        }
    }

    /** Walks and nights for a week or month, when its tab shows it: finished days hardly change, so at most hourly. */
    override suspend fun loadSpan(span: WeekSpan) {
        if (span.days.isEmpty()) return // nothing is over yet
        val known = Reads.spans[span]
        if (known != null && span !in state.spans) state.spans[span] = known.first
        val at = SystemClock.elapsedRealtime()
        if (known != null && !due(known.second, at, PROFILE_MAX_AGE_MS)) return
        optional("hc.spanerror") { repo.span(span, granted) }.onSuccess {
            Reads.spans[span] = it to at
            state.spans[span] = it
            log.add("hc.span", "ms" to SystemClock.elapsedRealtime() - at, "days" to span.days.size)
        }.onFailure { if (span !in state.spans) state.spans[span] = WeekReads(null, null) } // steps and weight still show
    }

    private var stoppedJob: Job? = null

    /** Look for apps that stopped sharing; again on every refresh while one is listed, so it clears once data is back. */
    private suspend fun readStopped(g: Set<String>, force: Boolean) {
        if (!state.settings.shows(Card.STOPPED)) return
        val day = LocalDate.now()
        val at = SystemClock.elapsedRealtime()
        val showing = toWarn(state.stopped, state.dismissedStops).isNotEmpty()
        if (!force && !showing && Reads.stoppedOn == day && !due(Reads.stoppedAt, at, STOPPED_MAX_AGE_MS)) return
        optional("hc.stoppederror") { repo.stoppedSources(g) }.onSuccess {
            Reads.stopped = it
            Reads.stoppedAt = at
            Reads.stoppedOn = day
            state.stopped = it
            log.add("hc.stopped", "ms" to SystemClock.elapsedRealtime() - at, "kinds" to it.size)
        }
    }

    /** Day reads under way; a second caller waits for the same read. */
    private val inFlight = mutableMapOf<LocalDate, Deferred<Unit>>()

    /** Read a day that isn't cached yet or went stale; a stale page stays shown until the new one is in. */
    override suspend fun loadDay(date: LocalDate) {
        if (stale.needsRead(date, state.days.containsKey(date))) refreshDay(date)
    }

    /** Read a day again, keeping the shown page until the new one is in. */
    private suspend fun refreshDay(date: LocalDate) {
        // In the activity's scope, so a page swiped away still finishes (and caches) its read.
        inFlight.getOrPut(date) {
            lifecycleScope.async(start = CoroutineStart.LAZY) { try { readDay(date) } finally { inFlight.remove(date) } }
        }.await()
    }

    private suspend fun readDay(date: LocalDate) {
        val t0 = System.currentTimeMillis()
        val read = attempt { repo.day(date, granted) }
        log.add("hc.day", "ms" to System.currentTimeMillis() - t0, "vitalsMs" to repo.lastVitalsMs)
        read.onSuccess { v ->
            state.days[date] = v
            stale.read(date)
            state.failedDays.remove(date)
            if (date == LocalDate.now()) todayRead(v)
        }.onFailure {
            log.add("hc.dayerror", "kind" to it.javaClass.simpleName)
            state.failedDays[date] = it.message ?: "Couldn't read this day"
        }
    }

    private fun todayRead(v: DayView) {
        log.add("hc.vitals", "heart" to (v.vitals.heart != null), "sleep" to (v.vitals.sleep != null),
            "spo2" to (v.vitals.spo2 != null), "err" to (repo.lastVitalsError ?: "none"))
        prefs.cacheSteps(v.day.steps)
        StepsWidget.refresh(this)
        if (v.day.steps < prefs.goal) return
        Reminder.dismiss(this) // a "steps to go" note would be out of date
        val today = LocalDate.now().toString()
        if (prefs.celebrated != today) {
            prefs.celebrated = today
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
    suspend fun loadSpan(span: WeekSpan)
    suspend fun workoutStats(w: Workout): WorkoutStats?
    /** What Health Connect holds per data type (null if it couldn't be read). */
    suspend fun inventory(): List<TypeStatus>?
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
    fun setCardShown(card: Card, shown: Boolean)
    /** Hide the warning for these stops for good (a new stop warns again). */
    fun dismissStopped(stops: List<Stopped>)
    fun exportCsv()
    fun logText(): String
    fun clearLog()
}
