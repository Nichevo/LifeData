package app.lifedata.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.time.Instant

/**
 * Reader for the car-trip files a mileage app writes to Dropbox (format v1):
 * manifest.json is the index and commit point, trips/<year>/<id>.json holds one trip,
 * and deleted trips are listed in the manifest. LifeData only reads these files.
 */
object MileageLog {
    const val SUPPORTED_VERSION = 1

    class NewerVersionException(val version: Int) : Exception("Written in format version $version; this LifeData understands version $SUPPORTED_VERSION")

    data class Entry(val id: String, val path: String, val revision: String, val startMs: Long?, val endMs: Long?)
    data class Removed(val id: String, val mergedInto: String?)
    data class Manifest(val includesTrack: Boolean, val trips: List<Entry>, val deleted: List<Removed>)

    data class Stop(val arriveMs: Long, val departMs: Long, val lat: Double?, val lon: Double?, val name: String?)
    data class Fix(val timeMs: Long, val lat: Double, val lon: Double, val speedMps: Float?, val altM: Float?, val accuracyM: Float?)

    data class Trip(
        val id: String,
        val revision: String,
        val title: String?,
        val notes: String?,
        val vehicle: String?,
        val startMs: Long,
        val endMs: Long,
        val startPlace: String?,
        val endPlace: String?,
        val distanceKm: Double?,
        val movingS: Long?,
        val maxKmh: Double?,
        val stops: List<Stop>,
        val trafficLights: Int?,
        val stoppedAtLights: Int?,
        val waitAtLightsS: Long?,
        val weather: String?,
        val tempC: Double?,
        val expenses: List<Pair<String, Double>>,
        val track: List<Fix>,
    )

    /** What to do after reading a manifest, given the revisions already imported (id -> revision). */
    data class Plan(val fetch: List<Entry>, val remove: List<Removed>)

    private val json = Json { ignoreUnknownKeys = true }

    fun parseManifest(text: String): Manifest {
        val o = json.parseToJsonElement(text).jsonObject
        checkVersion(o)
        val trips = o.arr("trips").mapNotNull { e ->
            val t = e as? JsonObject ?: return@mapNotNull null
            Entry(t.str("id") ?: return@mapNotNull null, t.str("path") ?: return@mapNotNull null, t.str("revision") ?: "",
                t.str("start_utc")?.let(::utc), t.str("end_utc")?.let(::utc))
        }
        val deleted = o.arr("deleted").mapNotNull { e ->
            val d = e as? JsonObject ?: return@mapNotNull null
            Removed(d.str("id") ?: return@mapNotNull null, d.str("merged_into"))
        }
        return Manifest(o.bool("includes_track") ?: true, trips, deleted)
    }

    /** [skip] are trips you deleted here, which mustn't come back. */
    fun plan(m: Manifest, known: Map<String, String>, skip: Set<String> = emptySet()): Plan {
        val current = m.trips.map { it.id }.toSet()
        val fetch = m.trips.filter { it.id !in skip && known[it.id] != it.revision }
        val tombstones = m.deleted.associateBy { it.id }
        // Anything imported before but no longer listed is gone: merged, deleted, or (not listed) treated as deleted.
        val remove = known.keys.filter { it !in current }.map { tombstones[it] ?: Removed(it, null) }
        return Plan(fetch, remove)
    }

    fun parseTrip(text: String): Trip {
        val o = json.parseToJsonElement(text).jsonObject
        checkVersion(o)
        val start = o.obj("start"); val end = o.obj("end")
        val startMs = start?.str("time_utc")?.let(::utc) ?: error("Trip has no start time")
        val endMs = end?.str("time_utc")?.let(::utc) ?: (startMs + (o.num("duration_s")?.toLong() ?: 0) * 1000)
        val roads = o.obj("roads"); val weather = o.obj("weather")
        val track = o.obj("track")?.let { t ->
            val fields = t.arr("fields").map { (it as? JsonPrimitive)?.content }
            fun col(name: String) = fields.indexOf(name)
            val ti = col("t_utc"); val la = col("lat"); val lo = col("lon"); val sp = col("speed_mps"); val al = col("alt_m"); val ac = col("accuracy_m")
            if (ti < 0 || la < 0 || lo < 0) emptyList() else t.arr("points").mapNotNull { p ->
                val a = p as? JsonArray ?: return@mapNotNull null
                fun d(i: Int) = if (i < 0 || i >= a.size) null else (a[i] as? JsonPrimitive)?.doubleOrNull
                Fix(((d(ti) ?: return@mapNotNull null) * 1000).toLong(), d(la) ?: return@mapNotNull null, d(lo) ?: return@mapNotNull null,
                    d(sp)?.toFloat(), d(al)?.toFloat(), d(ac)?.toFloat())
            }
        }.orEmpty()
        return Trip(
            id = o.str("id") ?: error("Trip has no id"),
            revision = o.str("revision") ?: "",
            title = o.str("title") ?: o.str("name"),
            notes = o.str("notes"),
            vehicle = o.obj("vehicle")?.str("name"),
            startMs = startMs, endMs = endMs,
            startPlace = start.obj("place")?.str("name"),
            endPlace = end?.obj("place")?.str("name"),
            distanceKm = o.num("distance_km"),
            movingS = o.num("moving_s")?.toLong(),
            maxKmh = o.num("max_kmh"),
            stops = o.arr("stops").mapNotNull { e ->
                val s = e as? JsonObject ?: return@mapNotNull null
                Stop(s.str("arrive_utc")?.let(::utc) ?: return@mapNotNull null, s.str("depart_utc")?.let(::utc) ?: return@mapNotNull null,
                    s.num("lat"), s.num("lon"), s.str("name") ?: s.obj("place")?.str("name"))
            },
            trafficLights = roads?.num("traffic_lights_passed")?.toInt(),
            stoppedAtLights = roads?.num("stopped_at_lights")?.toInt(),
            waitAtLightsS = roads?.num("wait_at_lights_s")?.toLong(),
            weather = weather?.str("label"),
            tempC = weather?.num("temp_c"),
            expenses = o.arr("expenses").mapNotNull { e ->
                val x = e as? JsonObject ?: return@mapNotNull null
                (x.str("description") ?: x.str("kind") ?: "Cost") to (x.num("amount") ?: return@mapNotNull null)
            },
            track = track,
        )
    }

    /** The trip file without its GPS track: small enough to keep with the trip for the details screen. */
    fun withoutTrack(text: String): String {
        val o = json.parseToJsonElement(text).jsonObject
        return JsonObject(o.filterKeys { it != "track" }).toString()
    }

    private fun checkVersion(o: JsonObject) {
        val v = o.num("schema_version")?.toInt() ?: 1
        if (v > SUPPORTED_VERSION) throw NewerVersionException(v)
    }

    private fun utc(s: String): Long? = runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()
    private fun JsonObject?.str(k: String): String? = (this?.get(k) as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject?.num(k: String): Double? = (this?.get(k) as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
    private fun JsonObject?.bool(k: String): Boolean? = (this?.get(k) as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject?.obj(k: String): JsonObject? = this?.get(k) as? JsonObject
    private fun JsonObject?.arr(k: String): List<JsonElement> = (this?.get(k) as? JsonArray) ?: emptyList()
}
