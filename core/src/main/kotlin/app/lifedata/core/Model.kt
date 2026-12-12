package app.lifedata.core

/** A single recorded location fix. Times are epoch milliseconds (UTC). */
data class GeoPoint(
    val timeMs: Long,
    val lat: Double,
    val lon: Double,
    val accuracyM: Float = 20f,
    val speedMps: Float? = null,
)

/** How someone moved between two places. */
enum class TravelMode { STILL, WALKING, RUNNING, CYCLING, DRIVING, BUS, TRAIN, FLYING, BOAT, UNKNOWN }

/** A segment of the day: either a stay at a place or a trip between places. */
sealed interface Segment {
    val startMs: Long
    val endMs: Long
    val durationMs: Long get() = endMs - startMs
}

data class VisitSegment(
    override val startMs: Long,
    override val endMs: Long,
    val lat: Double,
    val lon: Double,
    /** Radius (m) that contained most of the visit's points; useful for geofences. */
    val radiusM: Double,
    val pointCount: Int,
) : Segment

data class TripSegment(
    override val startMs: Long,
    override val endMs: Long,
    val distanceM: Double,
    val mode: TravelMode,
    val points: List<GeoPoint>,
) : Segment
