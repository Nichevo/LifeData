package app.lifedata.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.OffsetDateTime

data class ImportedVisit(
    val startMs: Long,
    val endMs: Long,
    val lat: Double,
    val lon: Double,
    val name: String? = null,
    val googlePlaceId: String? = null,
    /** HOME, WORK etc. when Google knew it; used to pre-fill categories. */
    val semanticType: String? = null,
)

data class ImportedTrip(
    val startMs: Long,
    val endMs: Long,
    val distanceM: Double,
    val mode: TravelMode,
)

data class ImportResult(
    val visits: List<ImportedVisit>,
    val trips: List<ImportedTrip>,
    val points: List<GeoPoint>,
    val format: String,
) {
    val isEmpty get() = visits.isEmpty() && trips.isEmpty() && points.isEmpty()
}

/**
 * Reads the files Google gives you for Timeline / Location History:
 *  - the Android on-device export (Settings > Location > Timeline > Export), "semanticSegments"
 *  - the iPhone-style export, a top-level array of segments with "geo:" strings
 *  - old Google Takeout "Semantic Location History" monthly files ("timelineObjects")
 *  - old Google Takeout "Records.json" raw points ("locations")
 */
object GoogleTimelineImport {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(text: String): ImportResult {
        val root = json.parseToJsonElement(text)
        return when {
            root is JsonArray -> parseSegments(root, "ios-array")
            root is JsonObject && "semanticSegments" in root ->
                parseSegments(root["semanticSegments"]!!.jsonArray, "android-semanticSegments")
            root is JsonObject && "timelineObjects" in root -> parseTimelineObjects(root["timelineObjects"]!!.jsonArray)
            root is JsonObject && "locations" in root -> parseRecords(root["locations"]!!.jsonArray)
            else -> ImportResult(emptyList(), emptyList(), emptyList(), "unknown")
        }
    }

    // ---- Android on-device and iPhone-style exports -------------------------------------

    private fun parseSegments(segments: JsonArray, format: String): ImportResult {
        val visits = mutableListOf<ImportedVisit>()
        val trips = mutableListOf<ImportedTrip>()
        val points = mutableListOf<GeoPoint>()
        for (el in segments) {
            val seg = el as? JsonObject ?: continue
            val start = seg.str("startTime")?.let(::parseTime) ?: continue
            val end = seg.str("endTime")?.let(::parseTime) ?: start
            seg.obj("visit")?.let { v ->
                val cand = v.obj("topCandidate")
                val loc = cand?.get("placeLocation")
                val ll = when (loc) {
                    is JsonObject -> loc.str("latLng")?.let(::parseLatLng)
                    is JsonPrimitive -> parseLatLng(loc.content)
                    else -> null
                }
                if (ll != null) {
                    visits += ImportedVisit(
                        start, end, ll.first, ll.second,
                        googlePlaceId = cand?.str("placeId") ?: cand?.str("placeID"),
                        semanticType = cand?.str("semanticType")?.uppercase()?.removePrefix("INFERRED_"),
                    )
                }
            }
            seg.obj("activity")?.let { a ->
                val type = a.obj("topCandidate")?.str("type")
                val dist = a.num("distanceMeters") ?: 0.0
                trips += ImportedTrip(start, end, dist, modeOf(type))
            }
            (seg["timelinePath"] as? JsonArray)?.forEach { p ->
                val po = p as? JsonObject ?: return@forEach
                val ll = po.str("point")?.let(::parseLatLng) ?: return@forEach
                val t = po.str("time")?.let(::parseTime)
                    ?: po.num("durationMinutesOffsetFromStartTime")?.let { start + (it * 60_000).toLong() }
                    ?: return@forEach
                points += GeoPoint(t, ll.first, ll.second)
            }
        }
        return ImportResult(visits, trips, points.sortedBy { it.timeMs }, format)
    }

    // ---- Old Takeout ---------------------------------------------------------------------

    private fun parseTimelineObjects(objects: JsonArray): ImportResult {
        val visits = mutableListOf<ImportedVisit>()
        val trips = mutableListOf<ImportedTrip>()
        for (el in objects) {
            val o = el as? JsonObject ?: continue
            o.obj("placeVisit")?.let { pv ->
                val loc = pv.obj("location") ?: return@let
                val (s, e) = takeoutDuration(pv.obj("duration")) ?: return@let
                val lat = loc.num("latitudeE7")?.div(1e7) ?: return@let
                val lon = loc.num("longitudeE7")?.div(1e7) ?: return@let
                visits += ImportedVisit(
                    s, e, lat, lon,
                    name = loc.str("name"),
                    googlePlaceId = loc.str("placeId"),
                    semanticType = loc.str("semanticType")?.removePrefix("TYPE_"),
                )
            }
            o.obj("activitySegment")?.let { a ->
                val (s, e) = takeoutDuration(a.obj("duration")) ?: return@let
                trips += ImportedTrip(s, e, a.num("distance") ?: 0.0, modeOf(a.str("activityType")))
            }
        }
        return ImportResult(visits, trips, emptyList(), "takeout-semantic")
    }

    private fun parseRecords(locations: JsonArray): ImportResult {
        val points = locations.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val lat = o.num("latitudeE7")?.div(1e7) ?: return@mapNotNull null
            val lon = o.num("longitudeE7")?.div(1e7) ?: return@mapNotNull null
            val t = o.str("timestamp")?.let(::parseTime) ?: o.num("timestampMs")?.toLong() ?: return@mapNotNull null
            GeoPoint(t, lat, lon, accuracyM = (o.num("accuracy") ?: 20.0).toFloat(), speedMps = o.num("velocity")?.toFloat())
        }
        return ImportResult(emptyList(), emptyList(), points.sortedBy { it.timeMs }, "takeout-records")
    }

    private fun takeoutDuration(d: JsonObject?): Pair<Long, Long>? {
        d ?: return null
        val s = d.str("startTimestamp")?.let(::parseTime) ?: d.num("startTimestampMs")?.toLong() ?: return null
        val e = d.str("endTimestamp")?.let(::parseTime) ?: d.num("endTimestampMs")?.toLong() ?: return null
        return s to e
    }

    // ---- Helpers ---------------------------------------------------------------------------

    /** Accepts "-36.8485°, 174.7633°", "geo:-36.8485,174.7633" and "-36.8485,174.7633". */
    fun parseLatLng(s: String): Pair<Double, Double>? {
        val parts = s.removePrefix("geo:").replace("°", "").split(",").map { it.trim() }
        if (parts.size != 2) return null
        val lat = parts[0].toDoubleOrNull() ?: return null
        val lon = parts[1].toDoubleOrNull() ?: return null
        return lat to lon
    }

    fun parseTime(s: String): Long? = runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }
        .recoverCatching { Instant.parse(s).toEpochMilli() }
        .getOrElse { s.toLongOrNull() }

    fun modeOf(type: String?): TravelMode {
        val t = type?.uppercase()?.replace(' ', '_') ?: return TravelMode.UNKNOWN
        return when {
            "BUS" in t -> TravelMode.BUS
            "TRAIN" in t || "SUBWAY" in t || "TRAM" in t || "RAIL" in t -> TravelMode.TRAIN
            "FLYING" in t || "PLANE" in t -> TravelMode.FLYING
            "BOAT" in t || "FERRY" in t || "SAILING" in t -> TravelMode.BOAT
            "MOTORCYCL" in t || "MOTORBIK" in t -> TravelMode.DRIVING
            "CYCL" in t || "BICYCLE" in t -> TravelMode.CYCLING
            "RUN" in t -> TravelMode.RUNNING
            "WALK" in t || "ON_FOOT" in t || "HIKING" in t -> TravelMode.WALKING
            "VEHICLE" in t || "DRIV" in t || "CAR" in t || "MOTOR" in t || "TAXI" in t -> TravelMode.DRIVING
            "STILL" in t -> TravelMode.STILL
            else -> TravelMode.UNKNOWN
        }
    }

    private fun JsonObject.obj(key: String) = this[key] as? JsonObject
    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.content
    private fun JsonObject.num(key: String): Double? = (this[key] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.content.toDoubleOrNull() }
}
