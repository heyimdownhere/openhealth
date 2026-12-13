// Shown by Health Connect when the user asks why OpenHealth wants access
// (needed for the permission dialog to appear at all).
package app.openhealth

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.openhealth.data.Prefs
import app.openhealth.ui.AppTheme
import app.openhealth.ui.PadButton
import app.openhealth.ui.palFor

class PrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val theme = Prefs(this).theme
        setContent {
            val pal = palFor(theme)
            AppTheme(pal) {
                Column(Modifier.fillMaxSize().background(pal.bg).safeDrawingPadding().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("OpenHealth and Health Connect", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("OpenHealth has no internet access. Nothing it reads leaves this phone.")
                    Text("It reads steps, distance, calories, workouts, heart rate, heart rate variability, sleep, blood oxygen, weight, body fat, water and food that Samsung Health (phone and watch), OpenPad and your other apps saved in Health Connect, and shows them in one place. The only things it saves to Health Connect are what you type in (height, weight, water and food), so your other apps can use them, and, only if you turn on phone step counting in Settings, the steps from your phone's step sensor.")
                    Text("Remove access any time in Health Connect.", color = pal.dim)
                    PadButton("Close", { finish() }, bg = pal.accent, fg = pal.onAccent)
                }
            }
        }
    }
}
