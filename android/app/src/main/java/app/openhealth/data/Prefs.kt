package app.openhealth.data

import android.content.Context
import java.time.LocalDate

enum class ThemeChoice { AUTO, OLED, NAVY }

/** Cards on the day screen that can be hidden in Settings. Steps are always shown. */
enum class Card(val label: String) {
    ACTIVITY("Distance, calories, workout time"),
    SLEEP("Sleep"),
    HEART("Heart rate and blood oxygen"),
    HRV("Heart rate variability"),
    INTAKE("Water and food"),
    WEIGHT("Weight and height"),
    WEEK("Weekly summary"),
    CHART("Week and month chart"),
    WORKOUTS("Workouts"),
    STOPPED("Warning when an app stops sharing"),
}

/** Stored names back to cards; names from older or newer versions are ignored. */
fun parseHidden(names: Set<String>?): Set<Card> =
    names.orEmpty().mapNotNull { n -> Card.entries.firstOrNull { it.name == n } }.toSet()

const val DEFAULT_GOAL = 8000
const val GOAL_STEP = 500
val GOAL_RANGE = 1000..50000

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("openhealth", Context.MODE_PRIVATE)

    var goal: Int
        get() = p.getInt("goal", DEFAULT_GOAL).takeIf { it in GOAL_RANGE } ?: DEFAULT_GOAL
        set(v) = p.edit().putInt("goal", v.coerceIn(GOAL_RANGE)).apply()

    var miles: Boolean
        get() = p.getBoolean("miles", true)
        set(v) = p.edit().putBoolean("miles", v).apply()

    var theme: ThemeChoice
        get() = runCatching { ThemeChoice.valueOf(p.getString("theme", "AUTO")!!) }.getOrDefault(ThemeChoice.AUTO)
        set(v) = p.edit().putString("theme", v.name).apply()

    /** Evening reminder when the step goal isn't reached yet (off until turned on). */
    var reminderOn: Boolean
        get() = p.getBoolean("reminder.on", false)
        set(v) = p.edit().putBoolean("reminder.on", v).apply()

    /** Reminder time, minutes after midnight. */
    var reminderMinute: Int
        get() = p.getInt("reminder.minute", REMINDER_DEFAULT).takeIf { it in REMINDER_RANGE } ?: REMINDER_DEFAULT
        set(v) = p.edit().putInt("reminder.minute", v.coerceIn(REMINDER_RANGE)).apply()

    /** Own phone step counting (off until turned on; for when Samsung Health doesn't count phone steps). */
    var phoneStepsOn: Boolean
        get() = p.getBoolean("phonesteps.on", false)
        set(v) = p.edit().putBoolean("phonesteps.on", v).apply()

    /** The last step counter reading, or null before the first one. */
    var counter: CounterState?
        get() = if (!p.contains("phonesteps.at")) null else
            CounterState(p.getInt("phonesteps.boot", -1), p.getLong("phonesteps.counter", 0), p.getLong("phonesteps.at", 0))
        set(v) = p.edit().apply {
            if (v == null) remove("phonesteps.boot").remove("phonesteps.counter").remove("phonesteps.at")
            else putInt("phonesteps.boot", v.boot).putLong("phonesteps.counter", v.counter).putLong("phonesteps.at", v.at)
        }.apply()

    /** How the last step counter reading went: null = fine. */
    var phoneStepsProblem: PhoneStepsProblem?
        get() = p.getString("phonesteps.problem", null)?.let { n -> PhoneStepsProblem.entries.firstOrNull { it.name == n } }
        set(v) = p.edit().putString("phonesteps.problem", v?.name).apply()

    /** Cards hidden from the day screen (Settings → Today screen). */
    var hidden: Set<Card>
        get() = parseHidden(p.getStringSet("hidden.cards", null))
        set(v) = p.edit().putStringSet("hidden.cards", v.map { it.name }.toSet()).apply()

    /** Stopped-sharing warnings the user dismissed ([Stopped.key]). */
    var dismissedStops: Set<String>
        get() = p.getStringSet("stopped.dismissed", null).orEmpty().toSet()
        set(v) = p.edit().putStringSet("stopped.dismissed", v).apply()

    /** The day the "goal reached" buzz last played, so it plays once a day. */
    var celebrated: String?
        get() = p.getString("celebrated", null)
        set(v) = p.edit().putString("celebrated", v).apply()

    /** Health Connect lets the app read in the background (as of the app's last check): the widget reads only then. */
    var backgroundRead: Boolean
        get() = p.getBoolean("hc.background", false)
        set(v) = p.edit().putBoolean("hc.background", v).apply()

    /** Last step count the app saw today, for the widget when it can't read in the background. */
    fun cacheSteps(steps: Long, now: Long = System.currentTimeMillis()) =
        p.edit().putLong("cache.steps", steps).putLong("cache.at", now).putString("cache.day", LocalDate.now().toString()).apply()

    /** (steps, time) if the cache is from today, else null. */
    fun cachedSteps(): Pair<Long, Long>? =
        if (p.getString("cache.day", null) == LocalDate.now().toString()) p.getLong("cache.steps", 0) to p.getLong("cache.at", 0) else null
}
