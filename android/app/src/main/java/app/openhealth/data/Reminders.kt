// The evening step reminder: when it next fires and what it says (pure, unit tested).
package app.openhealth.data

import java.time.LocalTime
import java.time.ZonedDateTime

/** Minutes after midnight. */
const val REMINDER_DEFAULT = 19 * 60
const val REMINDER_STEP = 30
val REMINDER_RANGE = 6 * 60..23 * 60

/** Steps a minute at an easy walking pace, for "about N minutes of walking". */
private const val STEPS_PER_MINUTE = 100

/** The next time the reminder should fire: today at [minute] if that's still ahead, else tomorrow. */
fun nextReminder(now: ZonedDateTime, minute: Int): ZonedDateTime {
    val at = LocalTime.of(minute / 60, minute % 60)
    val today = now.toLocalDate().atTime(at).atZone(now.zone)
    return if (today.isAfter(now.plusSeconds(60))) today else now.toLocalDate().plusDays(1).atTime(at).atZone(now.zone)
}

data class ReminderText(val title: String, val body: String)

/**
 * What the reminder says, or null when the goal is reached (then it stays quiet).
 * [asOf] is the time of the count when it's the last one the app saw rather than a fresh read.
 */
fun reminderText(steps: Long, goal: Int, asOf: String? = null): ReminderText? {
    if (steps >= goal) return null
    val left = goal - steps
    if (asOf != null) return ReminderText("Step goal check",
        "At $asOf you were at ${fmtInt(steps)} of ${fmtInt(goal.toLong())} steps. Open OpenHealth for the latest count.")
    val minutes = ((left + STEPS_PER_MINUTE - 1) / STEPS_PER_MINUTE).let { ((it + 4) / 5) * 5 }
    val walk = if (minutes <= 120) " About $minutes minutes of walking." else ""
    return ReminderText("${fmtInt(left)} steps to go today", "${fmtInt(steps)} of ${fmtInt(goal.toLong())} so far.$walk")
}
