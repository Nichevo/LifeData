package app.lifedata.core

/** How you've said you always travel between two places, whichever way you're going. */
data class RouteRule(val placeA: Long, val placeB: Long, val mode: TravelMode) {
    fun covers(fromId: Long?, toId: Long?) = (fromId == placeA && toId == placeB) || (fromId == placeB && toId == placeA)
}

object RouteRules {
    /** The part of a journey a rule is about: the one that took you furthest. A walk to the car stays a walk. */
    fun mainLeg(j: Journey): JourneyLeg = j.legs.maxBy { it.distanceM }

    /** Whether a trip could have been made by [mode]. One at 60 km/h wasn't a bike ride, whatever the rule says. */
    fun fits(mode: TravelMode, distanceM: Double, ms: Long, speedsMps: List<Float> = emptyList()): Boolean {
        if (ms <= 0) return false
        val kmh = distanceM / 1000 / (ms / 3_600_000.0)
        if (mode == TravelMode.FLYING) return kmh > 100
        if (NeedsALook.doubt(distanceM, ms, mode) != null) return false
        // How fast you went for a tenth of the time on the move, so that one bad reading doesn't decide it.
        val moving = speedsMps.filter { it > 0.5f }.sorted()
        if (moving.size < MIN_READINGS) return true
        val fast = moving[moving.size * 9 / 10] * 3.6
        return when (mode) {
            TravelMode.WALKING -> fast <= 12
            TravelMode.RUNNING -> fast <= 25
            TravelMode.CYCLING -> fast <= 48
            TravelMode.DRIVING, TravelMode.BUS, TravelMode.TRAIN -> fast >= 12
            else -> true
        }
    }

    private const val MIN_READINGS = 8
}
