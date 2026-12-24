package app.lifedata.processing

import app.lifedata.core.Geo
import app.lifedata.data.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Works out each place's time zone, so times on a trip overseas show as the clocks there had
 * them. A place near one already known shares its zone. For the rest only the area is sent to
 * Open-Meteo (free, no key), rounded to about 10 km, and never a private place's: that only ever
 * shares the zone of a place nearby.
 */
object PlaceZones {
    private const val NEAR_M = 30_000.0
    private const val BATCH = 50

    suspend fun fill(db: AppDatabase) = withContext(Dispatchers.IO) {
        val open = db.places().needingZones().toMutableList()
        if (open.isEmpty()) return@withContext
        val known = db.places().allNow().filter { it.zone != null }.map { Triple(it.lat, it.lon, it.zone!!) }.toMutableList()
        suspend fun share() {
            val it = open.iterator()
            while (it.hasNext()) {
                val p = it.next()
                val near = known.minByOrNull { k -> Geo.distanceM(p.lat, p.lon, k.first, k.second) }?.takeIf { k -> Geo.distanceM(p.lat, p.lon, k.first, k.second) <= NEAR_M } ?: continue
                db.places().setZone(p.id, near.third)
                it.remove()
            }
        }
        share()
        open.filter { !it.isPrivate }.map { "%.1f".format(Locale.ROOT, it.lat) to "%.1f".format(Locale.ROOT, it.lon) }.distinct().chunked(BATCH).forEach { cells ->
            val zones = lookup(cells) ?: return@forEach
            cells.zip(zones).forEach { (c, z) -> if (z != null) known += Triple(c.first.toDouble(), c.second.toDouble(), z) }
        }
        share()
    }

    private fun lookup(cells: List<Pair<String, String>>): List<String?>? {
        val url = "https://api.open-meteo.com/v1/forecast?timezone=auto&latitude=${cells.joinToString(",") { it.first }}&longitude=${cells.joinToString(",") { it.second }}"
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 10_000; conn.readTimeout = 15_000
            if (conn.responseCode != 200) return null
            // One place comes back as an object, several as a list.
            val list = when (val r = JSONTokener(conn.inputStream.bufferedReader().readText()).nextValue()) {
                is JSONArray -> List(r.length()) { r.getJSONObject(it) }
                is JSONObject -> listOf(r)
                else -> return null
            }
            if (list.size != cells.size) null else list.map { it.optString("timezone").takeIf { z -> z.isNotBlank() } }
        } catch (e: Exception) {
            null // offline: tried again next time
        } finally {
            conn.disconnect()
        }
    }
}
