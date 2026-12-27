// The evening step reminder: one local notification at the chosen time, only on days
// the step goal isn't reached yet. Plain AlarmManager (inexact, no exact-alarm
// permission) and a receiver: no extra libraries, nothing leaves the phone.
package app.openhealth

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import app.openhealth.data.Prefs
import app.openhealth.data.nextReminder
import app.openhealth.data.reminderText
import java.time.ZonedDateTime

object Reminder {
    private const val CHANNEL = "reminder"
    private const val ID = 1
    const val ACTION_FIRE = "app.openhealth.REMINDER"

    private fun pending(ctx: Context) = PendingIntent.getBroadcast(ctx, 0,
        Intent(ctx, ReminderReceiver::class.java).setAction(ACTION_FIRE), PENDING_FLAGS)

    /** Set (or cancel) the next alarm from the saved settings. Safe to call any time. */
    fun schedule(ctx: Context) {
        val prefs = Prefs(ctx)
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = pending(ctx)
        if (!prefs.reminderOn) { am.cancel(pi); return }
        val at = nextReminder(ZonedDateTime.now(), prefs.reminderMinute).toInstant().toEpochMilli()
        // Inexact: within 10 minutes of the time, which lets Android batch it with other alarms.
        am.setWindow(AlarmManager.RTC_WAKEUP, at, 10 * 60_000L, pi)
    }

    /** Whether a notification would actually show. */
    fun allowed(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            ctx.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true

    fun post(ctx: Context, title: String, body: String) {
        if (!allowed(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Step reminder", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "One note in the evening when you haven't reached your step goal"
        })
        nm.notify(ID, Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setColor(0xFF30D158.toInt())
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .build())
    }

    /** Clear today's reminder once the goal is reached (it would be stale). */
    fun dismiss(ctx: Context) { ctx.getSystemService(NotificationManager::class.java)?.cancel(ID) }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Boot, app update, clock or time zone change: alarms are gone or off, so set it again.
        if (intent.action != Reminder.ACTION_FIRE) { Reminder.schedule(context); return }
        inBackground { try { remind(context) } finally { Reminder.schedule(context) } }
    }

    private suspend fun remind(context: Context) {
        val prefs = Prefs(context)
        if (!prefs.reminderOn) return
        // A fresh count needs background reading; otherwise use the last count the app saw today.
        // No count from today at all: stay quiet rather than guess.
        val fresh = freshSteps(context)
        val text = if (fresh != null) reminderText(fresh, prefs.goal)
            else prefs.cachedSteps()?.let { (steps, at) -> reminderText(steps, prefs.goal, clockTime(at)) }
        text?.let { Reminder.post(context, it.title, it.body) }
    }
}
