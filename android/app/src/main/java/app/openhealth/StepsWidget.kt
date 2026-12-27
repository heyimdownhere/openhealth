// Home-screen widget: today's steps and goal bar. It reads Health Connect in the
// background when the phone allows that; otherwise it shows the last count the
// app saw today. Plain RemoteViews: no extra libraries.
package app.openhealth

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.widget.RemoteViews
import app.openhealth.data.Prefs
import app.openhealth.data.fmtInt

class StepsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        inBackground {
            // Only if the user allowed it (as the app last saw); otherwise keep the cache.
            if (Prefs(context).backgroundRead) freshSteps(context)
            render(context, manager, ids)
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
            val views = RemoteViews(context.packageName, R.layout.widget_steps)
            fun show(steps: String, progress: Int, meta: String, description: String) {
                views.setTextViewText(R.id.steps, steps)
                views.setProgressBar(R.id.bar, goal, progress, false)
                views.setTextViewText(R.id.meta, meta)
                views.setContentDescription(R.id.root, description)
            }
            val of = "of ${fmtInt(goal.toLong())}"
            prefs.cachedSteps()?.let { (steps, at) ->
                show(fmtInt(steps), steps.coerceAtMost(goal.toLong()).toInt(), "$of · ${clockTime(at)}", "${fmtInt(steps)} $of steps today")
            } ?: show("–", 0, "Tap to update", "Steps today: tap to update")
            views.setOnClickPendingIntent(R.id.root, openApp(context))
            manager.updateAppWidget(ids, views)
        }
    }
}
