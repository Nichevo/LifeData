package app.lifedata.processing

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import app.lifedata.core.OsmCategories
import app.lifedata.data.PlaceEntity
import app.lifedata.data.Repository
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Gives new places a real name ("Pak'nSave", "12 Smith Street") and, where the map knows
 * what kind of place it is, a category (supermarket -> Shopping > Supermarkets).
 *
 * Uses OpenStreetMap's Nominatim (free, no key; limited to one request a second), and
 * falls back to Android's built-in geocoder for a street address.
 */
class PlaceNamer(private val context: Context, private val repo: Repository) {
    private val lock = Mutex()

    suspend fun nameAll() = lock.withLock {
        for (p in repo.db.places().needingNames()) {
            runCatching { name(p) }
            delay(1_100) // Nominatim usage policy: at most 1 request per second
        }
        runCatching { PlaceZones.fill(repo.db) }
    }

    private suspend fun name(p: PlaceEntity) {
        val osm = nominatim(p.lat, p.lon)
        val osmName = osm?.optString("name").orEmpty().takeIf { it.isNotBlank() }
        val osmClass = osm?.optString("category")?.takeIf { it.isNotBlank() }
        val osmType = osm?.optString("type")?.takeIf { it.isNotBlank() }
        val address = osm?.optJSONObject("address")?.let { shortAddress(it) } ?: androidAddress(p.lat, p.lon)

        val addr = osm?.optJSONObject("address")
        val city = addr?.let { a -> listOf("city", "town", "village", "hamlet", "county").map { a.optString(it) }.firstOrNull { it.isNotBlank() } }
        val country = addr?.optString("country")?.takeIf { it.isNotBlank() }
        if (osm == null) {
            // The lookup failed, so what kind of place it is stays open and is tried again next
            // time. An address from the phone is still better than coordinates.
            if (address != null) repo.fillPlace(p.id, address, null, null, null, null)
            return
        }
        // You may have named or filed the place while this was waiting for an answer, so only
        // what's still open is filled in.
        repo.fillPlace(p.id, osmName ?: address, OsmCategories.pathFor(osmClass, osmType),
            listOfNotNull(osmClass, osmType).joinToString("/").ifEmpty { "none" }, city, country)
    }

    private fun nominatim(lat: Double, lon: Double): JSONObject? {
        val url = URL("https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=18&addressdetails=1&lat=$lat&lon=$lon")
        val conn = url.openConnection() as HttpURLConnection
        return try {
            conn.setRequestProperty("User-Agent", "LifeData-Android/0.1 (personal location diary)")
            conn.setRequestProperty("Accept-Language", Locale.getDefault().toLanguageTag())
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            if (conn.responseCode != 200) null else JSONObject(conn.inputStream.bufferedReader().readText())
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun shortAddress(a: JSONObject): String? {
        val street = listOf(a.optString("house_number"), a.optString("road")).filter { it.isNotBlank() }.joinToString(" ")
        val area = listOf("suburb", "neighbourhood", "village", "town", "city").map { a.optString(it) }.firstOrNull { it.isNotBlank() }
        return listOf(street, area.orEmpty()).filter { it.isNotBlank() }.joinToString(", ").ifBlank { null }
    }

    @Suppress("DEPRECATION")
    private suspend fun androidAddress(lat: Double, lon: Double): String? {
        if (!Geocoder.isPresent()) return null
        val g = Geocoder(context, Locale.getDefault())
        val address = if (Build.VERSION.SDK_INT >= 33) {
            // It can also fail, or on some phones never answer, and naming mustn't wait for it for ever.
            withTimeoutOrNull(15_000) {
                suspendCancellableCoroutine { cont ->
                    g.getFromLocation(lat, lon, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) { if (cont.isActive) cont.resume(addresses.firstOrNull()) }
                        override fun onError(errorMessage: String?) { if (cont.isActive) cont.resume(null) }
                    })
                }
            }
        } else {
            runCatching { g.getFromLocation(lat, lon, 1)?.firstOrNull() }.getOrNull()
        } ?: return null
        val street = listOfNotNull(address.subThoroughfare, address.thoroughfare).joinToString(" ")
        return listOf(street, address.subLocality ?: address.locality.orEmpty()).filter { it.isNotBlank() }.joinToString(", ").ifBlank { null }
    }
}
