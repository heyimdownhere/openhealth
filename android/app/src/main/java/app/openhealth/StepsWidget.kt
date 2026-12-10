// Home-screen widget: today's steps and goal bar. It reads Health Connect in the
// background when the phone allows that; otherwise it shows the last count the
// app saw today. Plain RemoteViews: no extra libraries.
package app.openhealth

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import app.openhealth.data.HealthRepo
import app.openhealth.data.Prefs
import app.openhealth.data.fmtInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.DateFormat
import java.util.Date

class StepsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val prefs = Prefs(context)
                // Background read: only if the user allowed it (as the app last saw); otherwise keep the cache.
                if (prefs.backgroundRead) withTimeoutOrNull(8_000) { runCatching { HealthRepo(context).stepsToday() }.getOrNull() }
                    ?.let { prefs.cacheSteps(it) }
                render(context, manager, ids)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** Redraw every widget from the cached count (called by the app after each refresh). */
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, StepsWidget::class.java))
            if (ids.isNotEmpty()) render(context, manager, ids)
        }

        private fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val prefs = Prefs(context)
            val goal = prefs.goal
            val cached = prefs.cachedSteps()
            val views = RemoteViews(context.packageName, R.layout.widget_steps)
            if (cached != null) {
                val (steps, at) = cached
                views.setTextViewText(R.id.steps, fmtInt(steps))
                views.setProgressBar(R.id.bar, goal, steps.coerceAtMost(goal.toLong()).toInt(), false)
                views.setTextViewText(R.id.meta, "of ${fmtInt(goal.toLong())} · ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))}")
                views.setContentDescription(R.id.root, "${fmtInt(steps)} of ${fmtInt(goal.toLong())} steps today")
            } else {
                views.setTextViewText(R.id.steps, "–")
                views.setProgressBar(R.id.bar, goal, 0, false)
                views.setTextViewText(R.id.meta, "Tap to update")
                views.setContentDescription(R.id.root, "Steps today: tap to update")
            }
            val open = PendingIntent.getActivity(context, 0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            views.setOnClickPendingIntent(R.id.root, open)
            manager.updateAppWidget(ids, views)
        }
    }
}
