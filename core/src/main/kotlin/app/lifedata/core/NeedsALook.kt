package app.lifedata.core

/** What's worth checking by hand: the few things LifeData couldn't work out for itself. */
object NeedsALook {
    /** Why a trip's type looks wrong, or null if it doesn't. */
    fun doubt(distanceM: Double, ms: Long, mode: TravelMode): String? {
        if (ms <= 0 || distanceM < 300) return null
        val kmh = distanceM / 1000 / (ms / 3_600_000.0)
        return when (mode) {
            TravelMode.UNKNOWN -> "couldn't tell how you travelled"
            TravelMode.WALKING -> if (kmh > 8) "fast for a walk" else null
            TravelMode.RUNNING -> if (kmh > 18) "fast for a run" else null
            TravelMode.CYCLING -> if (kmh > 35) "fast for a bike" else if (kmh < 5) "slow for a bike" else null
            TravelMode.DRIVING, TravelMode.BUS, TravelMode.TRAIN -> if (kmh > 200) "too fast for the road" else if (kmh < 6 && ms > 10 * 60_000L) "slow for a drive" else null
            else -> null
        }
    }

    /** The likeliest types for a doubtful trip, best first, leaving out what it's marked as now. */
    fun likely(distanceM: Double, ms: Long, mode: TravelMode): List<TravelMode> {
        val kmh = if (ms > 0) distanceM / 1000 / (ms / 3_600_000.0) else 0.0
        val order = when {
            kmh > 200 -> listOf(TravelMode.FLYING, TravelMode.TRAIN)
            kmh > 30 -> listOf(TravelMode.DRIVING, TravelMode.TRAIN, TravelMode.BUS)
            kmh > 8 -> listOf(TravelMode.DRIVING, TravelMode.CYCLING, TravelMode.RUNNING)
            else -> listOf(TravelMode.WALKING, TravelMode.CYCLING, TravelMode.DRIVING)
        }
        return order.filter { it != mode }.take(2)
    }

    private val WORDS = listOf(
        5L to listOf("shop", "store", "mall", "market", "supermarket", "garden cent", "hardware", "pharmacy", "chemist", "bakery"),
        4L to listOf("gym", "pool", "fitness", "sports", "stadium", "yoga", "climb", "court", "hall", "track", "aquatic"),
    )

    /** A top-level category to suggest from a place's name, or null when it gives nothing away. */
    fun categoryFor(name: String): Long? = name.lowercase().let { n -> WORDS.firstOrNull { (_, words) -> words.any { it in n } }?.first }
}
