package app.lifedata.core

/** Which place you're at, and what to say when that changes. */
object Presence {
    data class Change(val placeId: Long, val arrived: Boolean)

    /** From one place to another: you left the first and arrived at the second. */
    fun changes(from: Long?, to: Long?): List<Change> =
        if (from == to) emptyList() else listOfNotNull(from?.let { Change(it, false) }, to?.let { Change(it, true) })

    /**
     * Whether a fix is clearly somewhere else. Walking to the letterbox, or a poor fix indoors,
     * isn't leaving, and neither is anywhere inside a border you've drawn.
     */
    fun hasLeft(place: KnownPlace, lat: Double, lon: Double, accuracyM: Double): Boolean {
        if (accuracyM > MAX_ACCURACY_M) return false
        val clear = CLEAR_M + accuracyM
        val border = place.area
        if (border != null) return !Area.contains(border, lat, lon) && Area.distanceToEdgeM(border, lat, lon) > clear
        return Geo.distanceM(lat, lon, place.lat, place.lon) > place.radiusM + clear
    }

    private const val MAX_ACCURACY_M = 100.0
    private const val CLEAR_M = 80.0
}
