package app.lifedata.core

data class KnownPlace(
    val id: Long,
    val name: String,
    val lat: Double,
    val lon: Double,
    val radiusM: Double,
    val categoryId: Long?,
)

/** Matches a detected visit to a saved place, so corrections stick to the place. */
object PlaceMatcher {
    /** The nearest saved place whose radius (plus a small margin) contains the point. */
    fun match(lat: Double, lon: Double, places: List<KnownPlace>, marginM: Double = 30.0): KnownPlace? =
        places.map { it to Geo.distanceM(lat, lon, it.lat, it.lon) }
            .filter { (p, d) -> d <= p.radiusM + marginM }
            .minByOrNull { it.second }?.first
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
