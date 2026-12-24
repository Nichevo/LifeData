package app.lifedata.processing

import app.lifedata.data.AppDatabase
import app.lifedata.data.PointEntity
import app.lifedata.data.nearPrivatePlaces
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Looks up ground height for a trip's points from Open-Meteo's terrain model (free, no key,
 * 90 m resolution). Much steadier than GPS height, and works for trips recorded before the
 * app saved GPS height. Results are saved so each point is only looked up once. Points in or near a
 * private place are never sent.
 */
object Elevation {
    private const val BATCH = 100

    /** Fills in [PointEntity.demM] for the given points; returns them updated. Fails quietly offline. */
    suspend fun fill(db: AppDatabase, points: List<PointEntity>, maxLookups: Int = 600): List<PointEntity> {
        val near = db.nearPrivatePlaces()
        val missing = points.filter { it.demM == null && !near(it.lat, it.lon) }
        if (missing.isEmpty()) return points
        // Long trips: look up an even sample and let the chart join the dots.
        val step = maxOf(1, missing.size / maxLookups)
        val wanted = missing.filterIndexed { i, _ -> i % step == 0 }
        val found = HashMap<Long, Float>()
        wanted.chunked(BATCH).forEach { chunk ->
            val heights = lookup(chunk) ?: return@forEach
            chunk.zip(heights).forEach { (p, h) -> if (h != null) found[p.id] = h }
        }
        if (found.isEmpty()) return points
        found.forEach { (id, h) -> db.points().setDem(id, h) }
        return points.map { p -> found[p.id]?.let { p.copy(demM = it) } ?: p }
    }

    private fun lookup(chunk: List<PointEntity>): List<Float?>? {
        val lat = chunk.joinToString(",") { "%.5f".format(java.util.Locale.ROOT, it.lat) }
        val lon = chunk.joinToString(",") { "%.5f".format(java.util.Locale.ROOT, it.lon) }
        val conn = URL("https://api.open-meteo.com/v1/elevation?latitude=$lat&longitude=$lon").openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 10_000; conn.readTimeout = 15_000
            if (conn.responseCode != 200) return null
            val arr = JSONObject(conn.inputStream.bufferedReader().readText()).getJSONArray("elevation")
            List(arr.length()) { i -> if (arr.isNull(i)) null else arr.getDouble(i).toFloat() }
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }
}
