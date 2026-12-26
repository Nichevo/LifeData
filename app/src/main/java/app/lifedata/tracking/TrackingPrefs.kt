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

    /** When the recorder was last known to be running, so the time it was off can be told apart from a quiet phone. */
    var lastSeenMs: Long
        get() = p.getLong("lastSeen", 0)
        set(v) = p.edit().putLong("lastSeen", v).apply()

    /** Since when Location has been switched off on the phone while recording, or 0. */
    var locationOffMs: Long
        get() = p.getLong("locationOff", 0)
        set(v) = p.edit().putLong("locationOff", v).apply()

    /** Whether recording has ever been switched on. Until then the app opens on the setup guide. */
    val everStarted: Boolean get() = p.contains("enabled")

    /** The last fix the "Recording has stopped" alert was about, so each stop is only reported once. */
    var alertedForMs: Long
        get() = p.getLong("alertedFor", 0)
        set(v) = p.edit().putLong("alertedFor", v).apply()

    /** Since when GPS has been on, or 0. Kept here so that a stop nobody saw coming doesn't lose it. */
    var gpsOnMs: Long
        get() = p.getLong("gpsOn", 0)
        set(v) = p.edit().putLong("gpsOn", v).apply()

    /** When the pause you asked for ends, or 0. See [Pausing]. */
    var pausedUntilMs: Long
        get() = p.getLong("pausedUntil", 0)
        set(v) = p.edit().putLong("pausedUntil", v).apply()

    val paused: Boolean get() = pausedUntilMs > System.currentTimeMillis()

    /** When recording last began again after a pause: until a fix arrives, nothing before then means it has stopped. */
    var resumedMs: Long
        get() = p.getLong("resumed", 0)
        set(v) = p.edit().putLong("resumed", v).apply()

    /** Whether you're known to be staying put just now, so the visit you're in can be drawn up to this moment. */
    val stillHere: Boolean get() = enabled && !paused && mode == TrackingService.MODE_STILL && locationOffMs == 0L

    var lastProcessedMs: Long
        get() = p.getLong("lastProcessed", 0)
        set(v) = p.edit().putLong("lastProcessed", v).apply()
}
