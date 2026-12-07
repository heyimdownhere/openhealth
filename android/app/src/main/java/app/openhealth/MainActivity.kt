package app.openhealth

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.openhealth.data.HealthRepo
import app.openhealth.data.Prefs
import app.openhealth.data.Snapshot
import app.openhealth.data.ThemeChoice
import app.openhealth.ui.AppTheme
import app.openhealth.ui.TodayScreen
import app.openhealth.ui.palFor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the screen shows. */
sealed interface Ui {
    data object Loading : Ui
    data object Unavailable : Ui
    data object NeedsAccess : Ui
    data class Ready(val data: Snapshot) : Ui
    data class Failed(val message: String) : Ui
}

class Settings(val goal: Int, val miles: Boolean, val theme: ThemeChoice)

class MainActivity : ComponentActivity() {
    private val repo by lazy { HealthRepo(this) }
    private val prefs by lazy { Prefs(this) }

    private var ui by mutableStateOf<Ui>(Ui.Loading)
    private var settings by mutableStateOf(Settings(0, true, ThemeChoice.AUTO))

    private val askAccess = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { reload() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        settings = Settings(prefs.goal, prefs.miles, prefs.theme)
        setContent {
            AppTheme(palFor(settings.theme)) {
                TodayScreen(
                    ui, settings,
                    onConnect = { askAccess.launch(HealthRepo.PERMISSIONS) },
                    onRefresh = ::reload,
                    onSettings = { goal, miles, theme ->
                        prefs.goal = goal; prefs.miles = miles; prefs.theme = theme
                        settings = Settings(goal, miles, theme)
                    },
                )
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
        ui = when {
            !repo.available -> Ui.Unavailable
            !runCatching { repo.hasAccess() }.getOrDefault(false) -> Ui.NeedsAccess
            else -> runCatching { Ui.Ready(repo.load()) }.getOrElse { Ui.Failed(it.message ?: "Couldn't read Health Connect") }
        }
    }
}
