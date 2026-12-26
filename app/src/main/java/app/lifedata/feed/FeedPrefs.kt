package app.lifedata.feed

import android.content.Context
import app.lifedata.core.DayFeed

/** What you've chosen to hand to your own apps. Both kinds are off until you turn them on. */
class FeedPrefs(context: Context) {
    private val p = context.getSharedPreferences("feed", Context.MODE_PRIVATE)

    /** A file for each finished day in Dropbox. */
    var daily: Boolean
        get() = p.getBoolean("daily", false)
        set(v) = p.edit().putBoolean("daily", v).apply()

    var parts: Set<DayFeed.Part>
        get() = p.getStringSet("parts", null)?.mapNotNull { n -> DayFeed.Part.entries.firstOrNull { it.name == n } }?.toSet() ?: DayFeed.Part.entries.toSet()
        set(v) = p.edit().putStringSet("parts", v.map { it.name }.toSet()).apply()

    /** What was last uploaded for each day ("2026-12-22=hash"), so a day that hasn't changed isn't sent again. */
    var uploaded: Map<String, Int>
        get() = p.getStringSet("uploaded", null).orEmpty().mapNotNull { s -> s.substringAfter('=').toIntOrNull()?.let { s.substringBefore('=') to it } }.toMap()
        set(v) = p.edit().putStringSet("uploaded", v.map { "${it.key}=${it.value}" }.toSet()).apply()

    /** A broadcast on this phone when you arrive or leave. */
    var signals: Boolean
        get() = p.getBoolean("signals", false)
        set(v) = p.edit().putBoolean("signals", v).apply()

    var places: Set<Long>
        get() = p.getStringSet("places", null).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()
        set(v) = p.edit().putStringSet("places", v.map { it.toString() }.toSet()).apply()

    /** The apps it goes to, by package name. */
    var apps: Set<String>
        get() = p.getStringSet("apps", null).orEmpty().toSet()
        set(v) = p.edit().putStringSet("apps", v).apply()

    /** The place you were last known to be at, or 0. */
    var atPlace: Long
        get() = p.getLong("at", 0)
        set(v) = p.edit().putLong("at", v).apply()

    /** "arrived at Work", and when. */
    var lastSent: Pair<String, Long>?
        get() = p.getString("lastSent", null)?.let { it to p.getLong("lastSentMs", 0) }
        set(v) = p.edit().putString("lastSent", v?.first).putLong("lastSentMs", v?.second ?: 0).apply()

    /** A place you'd chosen is now part of another. */
    fun placeMerged(from: Long, into: Long) {
        if (from in places) places = places - from + into
        if (atPlace == from) atPlace = into
    }

    /** After "Delete all my data": the places it's about are gone. */
    fun placesDeleted() = p.edit().remove("places").remove("at").remove("lastSent").remove("lastSentMs").remove("uploaded").apply()
}
