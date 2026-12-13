package app.lifedata.core

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Suggests a place's border and a zone inside it from where you've actually been, for you
 * to accept or adjust. Uses accurate fixes only and trims stray ones before drawing.
 */
object BoundarySuggest {
    private const val M_PER_DEG = 111_195.0

    /**
     * A border around the fixes recorded while you were at a place (visits and walks), trimmed
     * of the farthest 5% as strays, then widened by [paddingM]. Null if there's too little data.
     */
    fun border(points: List<TrackPoint>, paddingM: Double = 20.0, maxAccuracyM: Float = 40f): List<Pair<Double, Double>>? {
        val good = points.filter { it.accuracyM <= maxAccuracyM }
        if (good.size < 8) return null
        val cLat = median(good.map { it.lat }); val cLon = median(good.map { it.lon })
        val withDist = good.map { it to Geo.distanceM(cLat, cLon, it.lat, it.lon) }.sortedBy { it.second }
        val kept = withDist.take(maxOf(8, (withDist.size * 0.95).toInt())).map { it.first }
        val hull = hull(kept.map { it.lat to it.lon }, cLat)
        if (hull.size < 3) return null
        return pad(hull, paddingM, cLat)
    }

    /**
     * The spot where you sit still longest, as a square zone [sizeM] across (big enough for
     * indoor accuracy). [still] are fixes taken while not walking; each counts for the time
     * until the next fix (capped at 20 minutes). Returns the zone and its share of still time.
     */
    fun zone(still: List<TrackPoint>, sizeM: Double = 35.0, maxAccuracyM: Float = 40f): Pair<List<Pair<Double, Double>>, Double>? {
        val pts = still.filter { it.accuracyM <= maxAccuracyM }.sortedBy { it.timeMs }
        if (pts.size < 4) return null
        val weights = pts.mapIndexed { i, p -> ((pts.getOrNull(i + 1)?.timeMs ?: p.timeMs) - p.timeMs).coerceIn(60_000L, 20 * 60_000L).toDouble() }
        val total = weights.sum()
        val r = sizeM / 2
        // Densest spot: the fix with the most time recorded within half the zone size of it.
        val best = pts.indices.maxByOrNull { i ->
            pts.indices.sumOf { j -> if (Geo.distanceM(pts[i].lat, pts[i].lon, pts[j].lat, pts[j].lon) <= r) weights[j] else 0.0 }
        } ?: return null
        val near = pts.indices.filter { Geo.distanceM(pts[best].lat, pts[best].lon, pts[it].lat, pts[it].lon) <= r }
        val w = near.sumOf { weights[it] }
        val lat = near.sumOf { pts[it].lat * weights[it] } / w
        val lon = near.sumOf { pts[it].lon * weights[it] } / w
        val dLat = r / M_PER_DEG; val dLon = r / (M_PER_DEG * cos(Math.toRadians(lat)))
        val square = listOf(lat + dLat to lon - dLon, lat + dLat to lon + dLon, lat - dLat to lon + dLon, lat - dLat to lon - dLon)
        return square to (w / total)
    }

    /** Convex hull (monotone chain) in a flat local projection; returns (lat, lon) corners. */
    private fun hull(ll: List<Pair<Double, Double>>, lat0: Double): List<Pair<Double, Double>> {
        val k = cos(Math.toRadians(lat0))
        val p = ll.distinct().map { (la, lo) -> Triple(lo * k, la, la to lo) }.sortedWith(compareBy({ it.first }, { it.second }))
        if (p.size < 3) return p.map { it.third }
        fun cross(o: Triple<Double, Double, *>, a: Triple<Double, Double, *>, b: Triple<Double, Double, *>) =
            (a.first - o.first) * (b.second - o.second) - (a.second - o.second) * (b.first - o.first)
        val lower = ArrayList<Triple<Double, Double, Pair<Double, Double>>>()
        for (q in p) { while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), q) <= 0) lower.removeAt(lower.lastIndex); lower += q }
        val upper = ArrayList<Triple<Double, Double, Pair<Double, Double>>>()
        for (q in p.reversed()) { while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), q) <= 0) upper.removeAt(upper.lastIndex); upper += q }
        return (lower.dropLast(1) + upper.dropLast(1)).map { it.third }
    }

    /** Pushes each corner [m] metres out from the centre, so the edge isn't right on the data. */
    private fun pad(poly: List<Pair<Double, Double>>, m: Double, lat0: Double): List<Pair<Double, Double>> {
        val cLat = poly.map { it.first }.average(); val cLon = poly.map { it.second }.average()
        val k = cos(Math.toRadians(lat0))
        return poly.map { (la, lo) ->
            val y = (la - cLat) * M_PER_DEG; val x = (lo - cLon) * M_PER_DEG * k
            val a = atan2(y, x)
            (la + m * sin(a) / M_PER_DEG) to (lo + m * cos(a) / (M_PER_DEG * k))
        }
    }

    private fun median(v: List<Double>) = v.sorted().let { it[it.size / 2] }
}
