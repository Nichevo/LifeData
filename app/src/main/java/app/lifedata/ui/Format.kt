package app.lifedata.ui

import androidx.compose.ui.graphics.Color
import app.lifedata.core.DarkColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

object Fmt {
    /** 7h 05m, 45m, 1,203h */
    fun duration(ms: Long): String {
        val mins = abs(ms) / 60_000
        val h = mins / 60
        val m = mins % 60
        return when {
            h >= 100 -> "%,dh".format(h)
            h > 0 -> "${h}h %02dm".format(m)
            else -> "${m}m"
        }
    }

    /** Null is no change to speak of, because there's nothing to compare. */
    fun delta(ms: Long?): String = when {
        ms == null -> "–"
        abs(ms) < 60_000 -> "same"
        ms > 0 -> "▲ " + duration(ms)
        else -> "▼ " + duration(ms)
    }

    private val time = DateTimeFormatter.ofPattern("h:mm a")
    fun clock(ms: Long, zone: ZoneId): String = time.format(Instant.ofEpochMilli(ms).atZone(zone)).lowercase()

    /** "26 November" */
    fun day(d: java.time.LocalDate): String = DateTimeFormatter.ofPattern("d MMMM").format(d)

    /** "26 Nov 2026" */
    fun date(ms: Long, zone: ZoneId): String = DateTimeFormatter.ofPattern("d MMM yyyy").format(Instant.ofEpochMilli(ms).atZone(zone))

    /** "today at 3:05 pm", "yesterday at 3:05 pm", "Mon 22 Dec at 3:05 pm" */
    fun dayAndClock(ms: Long, zone: ZoneId, now: Long = System.currentTimeMillis()): String {
        val day = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when (day) {
            today -> "today"
            today.minusDays(1) -> "yesterday"
            else -> DateTimeFormatter.ofPattern(if (day.year == today.year) "EEE d MMM" else "d MMM yyyy").format(day)
        } + " at " + clock(ms, zone)
    }

    /** "6:00 pm", with the day added when it isn't today: "6:00 am on Wed 23 Dec". */
    fun until(ms: Long, zone: ZoneId, now: Long = System.currentTimeMillis()): String = clock(ms, zone) +
        Instant.ofEpochMilli(ms).atZone(zone).let { at -> if (at.toLocalDate() == Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) "" else DateTimeFormatter.ofPattern(" 'on' EEE d MMM").format(at) }

    /** "just now", "2 minutes ago", then as [dayAndClock]. */
    fun ago(ms: Long, zone: ZoneId, now: Long = System.currentTimeMillis()): String = when (val mins = (now - ms) / 60_000) {
        0L -> "just now"
        1L -> "1 minute ago"
        in 2L..59L -> "$mins minutes ago"
        else -> dayAndClock(ms, zone, now)
    }

    /** The zone a place's clocks keep, or null when they showed the same as this phone's do. */
    fun placeZone(name: String?, atMs: Long, phone: ZoneId): ZoneId? = name?.let { runCatching { ZoneId.of(it) }.getOrNull() }
        ?.takeIf { Instant.ofEpochMilli(atMs).let { at -> it.rules.getOffset(at) != phone.rules.getOffset(at) } }

    /** "Tokyo time" */
    fun zoneName(z: ZoneId): String = z.id.substringAfterLast('/').replace('_', ' ') + " time"

    /** "9:05 am to 5:10 pm", with ", Tokyo time" added where the clocks there differ from this phone's. */
    fun clocks(startMs: Long, endMs: Long, placeZone: String?, phone: ZoneId): String {
        val there = placeZone(placeZone, startMs, phone) ?: placeZone(placeZone, endMs, phone)
        return "${clock(startMs, there ?: phone)} to ${clock(endMs, there ?: phone)}" + (there?.let { ", " + zoneName(it) } ?: "")
    }

    fun distance(m: Double) = if (m >= 1000) "%.1f km".format(m / 1000) else "%.0f m".format(m)

    /** For a group, a trip type or a tag: lightened in the dark, so it can still be seen. */
    fun color(argb: Long) = Color((if (Looks.dark) DarkColors.of(argb) else argb).toInt())
}
