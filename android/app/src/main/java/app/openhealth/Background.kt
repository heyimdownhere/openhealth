// Shared by the reminder, phone step counting and the widget, which run while the app is closed.
package app.openhealth

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.openhealth.data.HealthRepo
import app.openhealth.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.DateFormat
import java.util.Date

const val PENDING_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

/** Keep the receiver alive until [work] is done. */
fun BroadcastReceiver.inBackground(work: suspend () -> Unit) {
    val pending = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
        try { work() } finally { pending.finish() }
    }
}

/** For a tap on the widget or the reminder. */
fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(ctx, 0,
    Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PENDING_FLAGS)

/** Today's steps read now (and remembered), or null when Health Connect doesn't allow that in the background. */
suspend fun freshSteps(ctx: Context): Long? =
    withTimeoutOrNull(8_000) { runCatching { HealthRepo(ctx).stepsToday() }.getOrNull() }?.also { Prefs(ctx).cacheSteps(it) }

fun clockTime(at: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))
