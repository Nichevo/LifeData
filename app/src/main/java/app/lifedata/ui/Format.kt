package app.lifedata.ui

import androidx.compose.ui.graphics.Color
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

    fun delta(ms: Long): String = when {
        abs(ms) < 60_000 -> "same"
        ms > 0 -> "▲ " + duration(ms)
        else -> "▼ " + duration(ms)
    }

    private val time = DateTimeFormatter.ofPattern("h:mm a")
    fun clock(ms: Long, zone: ZoneId): String = time.format(Instant.ofEpochMilli(ms).atZone(zone)).lowercase()

    fun distance(m: Double) = if (m >= 1000) "%.1f km".format(m / 1000) else "%.0f m".format(m)

    fun color(argb: Long) = Color(argb.toInt())
}
