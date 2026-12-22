package app.lifedata.data

import app.lifedata.core.CategoryTree
import app.lifedata.core.NeedsALook
import app.lifedata.core.TimeEntry
import app.lifedata.core.TravelMode

data class PlaceToCheck(val place: PlaceEntity, val visits: Int, val ms: Long, val lastMs: Long, /** Categories to suggest, best first. */ val likely: List<Long>)
data class TripToCheck(val trip: TripEntity, val why: String, val likely: List<TravelMode>)

/** What LifeData couldn't work out and you could settle in a tap. Most time first in each list. */
data class LookList(val unnamed: List<PlaceToCheck>, val other: List<PlaceToCheck>, val trips: List<TripToCheck>) {
    val size get() = unnamed.size + other.size + trips.size

    companion object {
        val EMPTY = LookList(emptyList(), emptyList(), emptyList())
        private const val HOUR = 3_600_000L
        private const val TRIP_DAYS_MS = 60 * 24 * HOUR
        /** A name that's only coordinates, or a street number and road. */
        private val ADDRESS = Regex("""\d+[A-Za-z]?([-/]\d+[A-Za-z]?)? \D.*""")
        private fun unnamed(name: String) = name.startsWith("Place near ") || ADDRESS.matches(name)

        /** [named] are the ids of places whose name you've said is fine. */
        fun of(places: List<PlaceEntity>, entries: List<TimeEntry>, trips: List<TripEntity>, named: Set<Long>, tree: CategoryTree, nowMs: Long): LookList {
            val visits = entries.filter { it.placeId != null }.groupBy { it.placeId!! }
            // The categories you use most, to suggest where nothing better is known.
            val usual = entries.asSequence().filter { it.placeId != null }
                .mapNotNull { e -> tree.rootOf(e.categoryId)?.id }
                .filter { it != CategoryTree.OTHER_ID && it != CategoryTree.HOME_ID && it != 2L && it != CategoryTree.TRAVEL_ID }
                .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key } + listOf(3L, 5L, 4L)
            fun check(p: PlaceEntity): PlaceToCheck? {
                val v = visits[p.id] ?: return null
                val ms = v.sumOf { it.endMs - it.startMs }
                // Somewhere you stopped once for a few minutes isn't worth your time.
                if (v.size < 2 && ms < HOUR) return null
                val likely = (listOfNotNull(NeedsALook.categoryFor(p.name)) + usual).distinct().filter { it in tree.byId }.take(2)
                return PlaceToCheck(p, v.size, ms, v.maxOf { it.endMs }, likely)
            }
            val checked = places.mapNotNull(::check).sortedByDescending { it.ms }
            val nameless = checked.filter { unnamed(it.place.name) && it.place.id !in named }
            val ids = nameless.mapTo(HashSet()) { it.place.id }
            return LookList(
                unnamed = nameless,
                other = checked.filter { it.place.id !in ids && !it.place.categoryUserSet && (it.place.categoryId ?: CategoryTree.OTHER_ID) == CategoryTree.OTHER_ID },
                trips = trips.filter { it.source == "auto" && it.startMs >= nowMs - TRIP_DAYS_MS }.mapNotNull { t ->
                    val mode = TravelMode.entries.firstOrNull { it.name == t.mode } ?: TravelMode.UNKNOWN
                    val ms = t.endMs - t.startMs
                    NeedsALook.doubt(t.distanceM, ms, mode)?.let { TripToCheck(t, it, NeedsALook.likely(t.distanceM, ms, mode)) }
                }.sortedByDescending { it.trip.endMs - it.trip.startMs },
            )
        }
    }
}
