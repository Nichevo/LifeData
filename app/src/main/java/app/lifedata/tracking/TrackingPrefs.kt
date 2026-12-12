package app.lifedata.tracking

import android.content.Context

/** Small persisted switches for the recorder. */
class TrackingPrefs(context: Context) {
    private val p = context.getSharedPreferences("tracking", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = p.getBoolean("enabled", false)
        set(v) = p.edit().putBoolean("enabled", v).apply()

    /** "MOVING" or "STILL". */
    var mode: String
        get() = p.getString("mode", "MOVING") ?: "MOVING"
        set(v) = p.edit().putString("mode", v).apply()

    var lastProcessedMs: Long
        get() = p.getLong("lastProcessed", 0)
        set(v) = p.edit().putLong("lastProcessed", v).apply()
}
