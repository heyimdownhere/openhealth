package app.openhealth

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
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
import app.openhealth.data.DayView
import app.openhealth.data.HealthRepo
import app.openhealth.data.Prefs
import app.openhealth.data.ThemeChoice
import app.openhealth.data.Workout
import app.openhealth.data.WorkoutStats
import app.openhealth.ui.AppTheme
import app.openhealth.ui.HomeScreen
import app.openhealth.ui.palFor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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

class Settings(val goal: Int, val miles: Boolean, val theme: ThemeChoice)

/** Everything the screen shows; the activity owns it, the UI only reads it. */
class AppState {
    var access by mutableStateOf<Access>(Access.Loading)
    var settings by mutableStateOf(Settings(0, true, ThemeChoice.AUTO))
    /** Daily steps for the last [HISTORY_DAYS] days, today last. */
    var history by mutableStateOf<List<DaySteps>>(emptyList())
    val days = mutableStateMapOf<LocalDate, DayView>()
    val failedDays = mutableStateMapOf<LocalDate, String>()
    var updatedAt by mutableStateOf<Instant?>(null)
    var refreshing by mutableStateOf(false)
    /** Bumped when today's goal is first reached, to play the buzz once. */
    var celebrate by mutableIntStateOf(0)
    var samsungInstalled by mutableStateOf(false)
}

const val HISTORY_DAYS = 366
private const val SAMSUNG = "com.sec.android.app.shealth"

class MainActivity : ComponentActivity() {
    private val repo by lazy { HealthRepo(this) }
    private val prefs by lazy { Prefs(this) }
    private val state = AppState()

    private val askAccess = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { reload() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        state.settings = Settings(prefs.goal, prefs.miles, prefs.theme)
        setContent {
            AppTheme(palFor(state.settings.theme)) {
                HomeScreen(state, object : Actions {
                    override fun connect() = askAccess.launch(repo.permissions())
                    override fun refresh() = reload()
                    override suspend fun loadDay(date: LocalDate) = this@MainActivity.loadDay(date)
                    override suspend fun workoutStats(w: Workout): WorkoutStats? = runCatching { repo.workoutStats(w) }.getOrNull()
                    override fun openSamsung() {
                        packageManager.getLaunchIntentForPackage(SAMSUNG)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }
                    override fun goalReached() = Toast.makeText(this@MainActivity, "Daily goal reached", Toast.LENGTH_SHORT).show()
                    override fun setSettings(goal: Int, miles: Boolean, theme: ThemeChoice) {
                        prefs.goal = goal; prefs.miles = miles; prefs.theme = theme
                        state.settings = Settings(prefs.goal, miles, theme)
                        StepsWidget.refresh(this@MainActivity)
                    }
                })
            }
        }
        // Health Connect allows reads only while the app is on screen: refresh on
        // every return to the app, and every 5 minutes while it stays open.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) { load(); delay(5 * 60_000L) }
            }
        }
    }

    private fun reload() { lifecycleScope.launch { load() } }

    private suspend fun load() {
        if (state.refreshing) return
        state.refreshing = true
        try {
            state.samsungInstalled = packageManager.getLaunchIntentForPackage(SAMSUNG) != null
            state.access = when {
                !repo.available -> Access.Unavailable
                !runCatching { repo.hasAccess() }.getOrDefault(false) -> Access.Needed
                else -> runCatching {
                    state.history = repo.history(HISTORY_DAYS)
                    // Keep pages already shown on screen; refresh today and drop the rest.
                    val keep = state.days.keys.toList()
                    state.days.clear(); state.failedDays.clear()
                    (keep + LocalDate.now()).distinct().forEach { loadDay(it) }
                    state.updatedAt = Instant.now()
                    Access.Ready
                }.getOrElse { Access.Failed(it.message ?: "Couldn't read Health Connect") }
            }
        } finally {
            state.refreshing = false
        }
    }

    private val inFlight = mutableSetOf<LocalDate>()

    private suspend fun loadDay(date: LocalDate) {
        if (state.days.containsKey(date) || !inFlight.add(date)) return
        try { load1(date) } finally { inFlight.remove(date) }
    }

    private suspend fun load1(date: LocalDate) {
        runCatching { repo.day(date) }
            .onSuccess { v ->
                state.days[date] = v
                if (date == LocalDate.now()) today(v)
            }
            .onFailure { state.failedDays[date] = it.message ?: "Couldn't read this day" }
    }

    private fun today(v: DayView) {
        prefs.cacheSteps(v.day.steps)
        StepsWidget.refresh(this)
        val todayKey = LocalDate.now().toString()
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
    suspend fun loadDay(date: LocalDate)
    suspend fun workoutStats(w: Workout): WorkoutStats?
    fun openSamsung()
    fun goalReached()
    fun setSettings(goal: Int, miles: Boolean, theme: ThemeChoice)
}
