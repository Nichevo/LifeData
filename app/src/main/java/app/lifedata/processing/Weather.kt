package app.lifedata.processing

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.Locale

data class DayWeather(val code: Int, val maxC: Double, val minC: Double, val rainMm: Double, val windKmh: Double) {
    val icon: String get() = when (code) {
        0, 1 -> "☀️"; 2 -> "⛅"; 3 -> "☁️"; 45, 48 -> "🌫️"
        in 51..67, in 80..82 -> "🌧️"; in 71..77, 85, 86 -> "🌨️"; in 95..99 -> "⛈️"
        else -> ""
    }

    /** Just the icon and the high, e.g. "☀️ 22°". */
    val short: String get() = "$icon %.0f°".format(maxC).trim()

    /** e.g. "☀️ 22° / 14°, light wind" */
    val long: String get() {
        val wind = when { windKmh < 20 -> "light wind"; windKmh < 40 -> "breezy"; windKmh < 60 -> "windy"; else -> "very windy" }
        return "$icon %.0f° / %.0f°".format(maxC, minC).trim() + (if (rainMm >= 1) ", %.0f mm rain".format(rainMm) else "") + ", $wind"
    }
}

/**
 * A day's weather from Open-Meteo (free, no key). Only an area is sent, rounded to about 10 km.
 * Finished days are saved so each is only looked up once.
 */
object Weather {
    private const val TODAY_FRESH_MS = 60 * 60_000L

    /** Drops saved weather, which holds the rough area of each day. */
    fun forget(context: Context) = context.getSharedPreferences("weather", Context.MODE_PRIVATE).edit().clear().apply()

    suspend fun on(context: Context, day: LocalDate, lat: Double, lon: Double): DayWeather? = withContext(Dispatchers.IO) {
        val today = LocalDate.now()
        if (day.isAfter(today)) return@withContext null
        val la = "%.1f".format(Locale.ROOT, lat); val lo = "%.1f".format(Locale.ROOT, lon)
        val store = context.getSharedPreferences("weather", Context.MODE_PRIVATE)
        val key = "$day|$la|$lo"
        val saved = store.getString(key, null)?.split("|")?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 6 }
        val savedWeather = saved?.let { DayWeather(it[0].toInt(), it[1], it[2], it[3], it[4]) }
        // The sixth number is when it was fetched, or 0 once the day is over and it won't change.
        if (saved != null && (saved[5] == 0.0 || System.currentTimeMillis() - saved[5] < TODAY_FRESH_MS)) return@withContext savedWeather

        val recent = "https://api.open-meteo.com/v1/forecast"
        val history = "https://archive-api.open-meteo.com/v1/archive"
        val hosts = if (day.isAfter(today.minusDays(30))) listOf(recent, history) else listOf(history)
        val w = hosts.firstNotNullOfOrNull { fetch(it, day, la, lo) } ?: return@withContext savedWeather
        val stamp = if (day.isBefore(today)) 0L else System.currentTimeMillis()
        store.edit().putString(key, "${w.code}|${w.maxC}|${w.minC}|${w.rainMm}|${w.windKmh}|$stamp").apply()
        w
    }

    private fun fetch(base: String, day: LocalDate, lat: String, lon: String): DayWeather? {
        val url = "$base?latitude=$lat&longitude=$lon&start_date=$day&end_date=$day&timezone=auto" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,wind_speed_10m_max"
        return runCatching {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 10_000; conn.readTimeout = 15_000
                if (conn.responseCode != 200) return null
                val d = JSONObject(conn.inputStream.bufferedReader().readText()).getJSONObject("daily")
                fun value(name: String) = d.getJSONArray(name).let { if (it.isNull(0)) null else it.getDouble(0) }
                DayWeather(
                    value("weather_code")?.toInt() ?: return null, value("temperature_2m_max") ?: return null, value("temperature_2m_min") ?: return null,
                    value("precipitation_sum") ?: 0.0, value("wind_speed_10m_max") ?: 0.0,
                )
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }
}
