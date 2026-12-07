package app.openhealth.data

import android.content.Context

enum class ThemeChoice { AUTO, OLED, NAVY }

const val DEFAULT_GOAL = 8000

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("openhealth", Context.MODE_PRIVATE)

    var goal: Int
        get() = p.getInt("goal", DEFAULT_GOAL).takeIf { it in 1000..50000 } ?: DEFAULT_GOAL
        set(v) = p.edit().putInt("goal", v).apply()

    var miles: Boolean
        get() = p.getBoolean("miles", true)
        set(v) = p.edit().putBoolean("miles", v).apply()

    var theme: ThemeChoice
        get() = runCatching { ThemeChoice.valueOf(p.getString("theme", "AUTO")!!) }.getOrDefault(ThemeChoice.AUTO)
        set(v) = p.edit().putString("theme", v.name).apply()
}
