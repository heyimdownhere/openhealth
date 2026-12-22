// Own phone step counting (opt-in, off by default): about every 15 minutes, read the phone's
// step counter and save the new steps to Health Connect. Meant for when Samsung Health no
// longer counts the phone's steps. Plain AlarmManager (inexact, batched with other alarms) and
// a receiver, set again after a restart: no extra libraries, nothing leaves the phone.
package app.openhealth

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.provider.Settings
import app.openhealth.data.HealthRepo
import app.openhealth.data.PHONE_STEPS_EVERY_MS
import app.openhealth.data.PhoneStepsProblem
import app.openhealth.data.Prefs
import app.openhealth.data.countSteps
import app.openhealth.data.splitAtMidnight
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.ZoneId
import kotlin.coroutines.resume

object PhoneStepCounter {
    const val ACTION_SAMPLE = "app.openhealth.PHONE_STEPS"
    /** The alarm, the app and a restart can all ask at once: one reading at a time. */
    private val lock = Mutex()

    private fun pending(ctx: Context) = PendingIntent.getBroadcast(ctx, 1,
        Intent(ctx, PhoneStepsReceiver::class.java).setAction(ACTION_SAMPLE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun hasSensor(ctx: Context): Boolean =
        ctx.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null

    /** The "Physical activity" permission the step counter needs. */
    fun motionAllowed(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    /** Set (or cancel) the repeating reading from the saved setting. Safe to call any time. */
    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = pending(ctx)
        if (!Prefs(ctx).phoneStepsOn) { am.cancel(pi); return }
        // Inexact and repeating: Android batches it with other alarms to save battery.
        am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + PHONE_STEPS_EVERY_MS, PHONE_STEPS_EVERY_MS, pi)
    }

    /** The step counter's current total, or null if it doesn't answer in time. */
    private suspend fun readCounter(ctx: Context): Long? {
        val sm = ctx.getSystemService(SensorManager::class.java) ?: return null
        val sensor = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: return null
        return withTimeoutOrNull(8_000) {
            suspendCancellableCoroutine { cont ->
                val l = object : SensorEventListener {
                    override fun onSensorChanged(e: SensorEvent) {
                        sm.unregisterListener(this)
                        if (cont.isActive) cont.resume(e.values[0].toLong())
                    }
                    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
                }
                cont.invokeOnCancellation { sm.unregisterListener(l) }
                if (!sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_NORMAL)) cont.resume(null)
            }
        }
    }

    /**
     * Take one reading and save any new steps. Returns true when steps were saved.
     * The reading is kept only once Health Connect has the steps, so a failed save is retried
     * (as a longer span) next time rather than lost. Settings shows how the last reading went.
     */
    suspend fun sample(ctx: Context): Boolean = lock.withLock {
        val prefs = Prefs(ctx)
        if (!prefs.phoneStepsOn) return false
        if (!motionAllowed(ctx)) { prefs.phoneStepsProblem = PhoneStepsProblem.MOTION; return false }
        // Some step sensors answer only while you move: no answer is normal when the phone lies still.
        val counter = readCounter(ctx) ?: return false
        val boot = Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1)
        val now = System.currentTimeMillis()
        val tick = countSteps(prefs.counter, boot, counter, now, now - SystemClock.elapsedRealtime())
        val span = tick.span
        if (span == null) { prefs.counter = tick.next; prefs.phoneStepsProblem = null; return false }
        return runCatching { HealthRepo(ctx).savePhoneSteps(splitAtMidnight(span, ZoneId.systemDefault())) }
            .onSuccess { prefs.counter = tick.next; prefs.phoneStepsProblem = null }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; prefs.phoneStepsProblem = PhoneStepsProblem.SAVE }
            .isSuccess
    }

    /** Start counting from now (the first reading is only the starting point). */
    suspend fun start(ctx: Context) {
        Prefs(ctx).counter = null; Prefs(ctx).phoneStepsProblem = null
        schedule(ctx)
        sample(ctx)
    }

    fun stop(ctx: Context) {
        Prefs(ctx).counter = null; Prefs(ctx).phoneStepsProblem = null
        schedule(ctx)
    }
}

class PhoneStepsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Prefs(context).phoneStepsOn) { PhoneStepCounter.schedule(context); return }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // After a restart or an app update the alarm is gone: set it again, then read
                // (just after a restart the counter has only the steps since then).
                if (intent.action != PhoneStepCounter.ACTION_SAMPLE) PhoneStepCounter.schedule(context)
                PhoneStepCounter.sample(context)
            } finally {
                pending.finish()
            }
        }
    }
}
