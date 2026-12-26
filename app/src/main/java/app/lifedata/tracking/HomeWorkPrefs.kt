package app.lifedata.tracking

import android.content.Context
import app.lifedata.core.WorkHours
import java.time.DayOfWeek

/** Your usual work hours, and whether to ask about days you're at home in them. */
class HomeWorkPrefs(context: Context) {
    private val p = context.getSharedPreferences("homeWork", Context.MODE_PRIVATE)

    var hours: WorkHours
        get() = WorkHours().let { usual ->
            WorkHours(p.getInt("start", usual.startMin), p.getInt("end", usual.endMin), p.getStringSet("days", null)?.mapNotNull { it.toIntOrNull() }?.map(DayOfWeek::of)?.toSet() ?: usual.days)
        }
        set(v) = p.edit().putInt("start", v.startMin).putInt("end", v.endMin).putStringSet("days", v.days.map { "${it.value}" }.toSet()).apply()

    var ask: Boolean
        get() = p.getBoolean("ask", true)
        set(v) = p.edit().putBoolean("ask", v).apply()

    /** The last question asked, so that each is only asked once. */
    var asked: String?
        get() = p.getString("asked", null)
        set(v) = p.edit().putString("asked", v).apply()
}
