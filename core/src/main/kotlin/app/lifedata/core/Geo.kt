package app.lifedata.core

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    private const val EARTH_RADIUS_M = 6_371_000.0

    /** Great-circle distance in metres. */
    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    fun distanceM(a: GeoPoint, b: GeoPoint) = distanceM(a.lat, a.lon, b.lat, b.lon)

    fun pathLengthM(points: List<GeoPoint>): Double =
        points.zipWithNext { a, b -> distanceM(a, b) }.sum()

    /** How far the path goes during [span]. A step that crosses an edge counts for the share of its time inside. */
    fun pathLengthM(points: List<GeoPoint>, span: Span): Double = points.zipWithNext { a, b ->
        val inside = minOf(b.timeMs, span.endMs) - maxOf(a.timeMs, span.startMs)
        if (inside <= 0) 0.0 else distanceM(a, b) * inside / (b.timeMs - a.timeMs)
    }.sum()
}
