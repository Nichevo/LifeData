package app.lifedata.core

data class KnownPlace(
    val id: Long,
    val name: String,
    val lat: Double,
    val lon: Double,
    val radiusM: Double,
    val categoryId: Long?,
    /** A border you drew, as (lat, lon) corners. When set, anywhere inside it is this place. */
    val area: List<Pair<Double, Double>>? = null,
)

/** Matches a detected visit to a saved place, so corrections stick to the place. */
object PlaceMatcher {
    /**
     * A place whose drawn border contains the point (or nearly: within [areaMarginM] of its
     * edge) wins. Otherwise the nearest saved place whose radius, plus a margin, contains it.
     */
    fun match(lat: Double, lon: Double, places: List<KnownPlace>, marginM: Double = 30.0, areaMarginM: Double = 25.0): KnownPlace? {
        places.filter { it.area != null && it.area.size >= 3 && Area.contains(it.area, lat, lon) }
            .minByOrNull { Area.sizeM2(it.area!!) }?.let { return it }
        places.filter { it.area != null && it.area.size >= 3 }
            .map { it to Area.distanceToEdgeM(it.area!!, lat, lon) }
            .filter { it.second <= areaMarginM }.minByOrNull { it.second }?.let { return it.first }
        return places.map { it to Geo.distanceM(lat, lon, it.lat, it.lon) }
            .filter { (p, d) -> d <= p.radiusM + marginM }
            .minByOrNull { it.second }?.first
    }
}

/** Geometry for drawn place borders. Small areas, so a flat local projection is plenty. */
object Area {
    private const val M_PER_DEG = 111_195.0

    private fun xy(poly: List<Pair<Double, Double>>, lat0: Double): List<Pair<Double, Double>> {
        val k = Math.cos(Math.toRadians(lat0))
        return poly.map { (la, lo) -> lo * M_PER_DEG * k to la * M_PER_DEG }
    }

    fun contains(poly: List<Pair<Double, Double>>, lat: Double, lon: Double): Boolean {
        var inside = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val (yi, xi) = poly[i]; val (yj, xj) = poly[j]
            if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    fun distanceToEdgeM(poly: List<Pair<Double, Double>>, lat: Double, lon: Double): Double {
        val pts = xy(poly, lat)
        val (px, py) = xy(listOf(lat to lon), lat).first()
        return pts.indices.minOf { i ->
            val (ax, ay) = pts[i]; val (bx, by) = pts[(i + 1) % pts.size]
            val dx = bx - ax; val dy = by - ay
            val t = if (dx == 0.0 && dy == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
            Math.hypot(px - (ax + t * dx), py - (ay + t * dy))
        }
    }

    /**
     * True when [points] clearly go outside the border, not just wobble over its edge: at least
     * two fixes more than 40 m out, beyond their own inaccuracy.
     */
    fun leaves(poly: List<Pair<Double, Double>>, points: List<GeoPoint>): Boolean =
        points.count { !contains(poly, it.lat, it.lon) && distanceToEdgeM(poly, it.lat, it.lon) > 40 + it.accuracyM } >= 2

    fun sizeM2(poly: List<Pair<Double, Double>>): Double {
        val pts = xy(poly, poly.first().first)
        return Math.abs(pts.indices.sumOf { i -> val (x1, y1) = pts[i]; val (x2, y2) = pts[(i + 1) % pts.size]; x1 * y2 - x2 * y1 }) / 2
    }

    fun centre(poly: List<Pair<Double, Double>>) = poly.map { it.first }.average() to poly.map { it.second }.average()

    /** Stored as "lat,lon;lat,lon;…". */
    fun encode(poly: List<Pair<Double, Double>>) = poly.joinToString(";") { "%.6f,%.6f".format(java.util.Locale.ROOT, it.first, it.second) }
    fun decode(s: String?): List<Pair<Double, Double>>? = s?.takeIf { it.isNotBlank() }?.split(";")?.mapNotNull { p ->
        val (a, b) = p.split(",").takeIf { it.size == 2 } ?: return@mapNotNull null
        (a.toDoubleOrNull() ?: return@mapNotNull null) to (b.toDoubleOrNull() ?: return@mapNotNull null)
    }?.takeIf { it.size >= 3 }
}

/**
 * Picks a category for a new place. Order: what Google called it on import
 * (HOME/WORK), then rough time-of-day patterns, otherwise "Other" for the user to fix.
 * Once the user reclassifies a place, its category is stored on the place and wins.
 */
object AutoCategorise {
    fun forNewPlace(semanticType: String?, visitStartsLocalHours: List<Int>, nightStays: Int): Long {
        when (semanticType?.uppercase()) {
            "HOME" -> return 1
            "WORK" -> return 2
        }
        // Somewhere you regularly spend the night is almost certainly home.
        if (nightStays >= 3) return 1
        // Weekday 8-10am arrivals, several times, look like work.
        if (visitStartsLocalHours.count { it in 7..10 } >= 4) return 2
        return CategoryTree.OTHER_ID
    }
}
