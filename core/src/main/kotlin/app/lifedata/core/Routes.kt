package app.lifedata.core

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/** One time you made a journey you repeat. */
data class RouteRun(val startMs: Long, val endMs: Long, val distanceM: Double, val mode: TravelMode) {
    val ms: Long get() = endMs - startMs
}

/** A journey you repeat, from one place to another. Oldest run first. */
data class Route(val fromId: Long, val toId: Long, val runs: List<RouteRun>, private val zone: ZoneId) {
    private val times = runs.map { it.ms }.sorted()
    /** The middle time, so one bad day doesn't shift it. */
    val usualMs: Long = times[times.size / 2]
    val bestMs: Long = times.first()
    val worstMs: Long = times.last()
    /** How you usually make it. */
    val mode: TravelMode = runs.groupingBy { it.mode }.eachCount().maxBy { it.value }.key

    private fun usual(some: List<RouteRun>) = some.map { it.ms }.sorted().let { it[it.size / 2] }

    /** Usual time by the half hour you left in (minutes since midnight), where there are enough runs to say. */
    val byDeparture: List<Pair<Int, Long>> = runs.groupBy { r -> Instant.ofEpochMilli(r.startMs).atZone(zone).let { (it.hour * 60 + it.minute) / 30 * 30 } }
        .filterValues { it.size >= MIN_GROUP }.map { (k, v) -> k to usual(v) }.sortedBy { it.first }

    val byWeekday: Map<DayOfWeek, Long> = runs.groupBy { Instant.ofEpochMilli(it.startMs).atZone(zone).dayOfWeek }
        .filterValues { it.size >= MIN_GROUP }.mapValues { usual(it.value) }

    private companion object { const val MIN_GROUP = 2 }
}

/** Groups repeated journeys by where they start and end. */
object Routes {
    private const val NEAR_MS = 10 * 60_000L
    const val MIN_RUNS = 4

    /** [visits] with a place and [trips], newest [sinceMs] onwards. Most repeated first. */
    fun of(visits: List<TimeEntry>, trips: List<TripInfo>, sinceMs: Long, zone: ZoneId): List<Route> {
        val stays = visits.filter { it.placeId != null }.sortedBy { it.startMs }
        val ends = stays.sortedBy { it.endMs }
        return trips.filter { it.startMs >= sinceMs && it.endMs > it.startMs }.mapNotNull { t ->
            val from = nearest(ends, t.startMs) { it.endMs } ?: return@mapNotNull null
            val to = nearest(stays, t.endMs) { it.startMs } ?: return@mapNotNull null
            if (from.placeId == to.placeId) null else (from.placeId!! to to.placeId!!) to RouteRun(t.startMs, t.endMs, t.distanceM, t.mode)
        }.groupBy({ it.first }, { it.second }).filterValues { it.size >= MIN_RUNS }
            .map { (k, v) -> Route(k.first, k.second, v.sortedBy { it.startMs }, zone) }.sortedByDescending { it.runs.size }
    }

    private fun nearest(sorted: List<TimeEntry>, at: Long, key: (TimeEntry) -> Long): TimeEntry? {
        val i = sorted.binarySearchBy(at) { key(it) }.let { if (it < 0) -it - 1 else it }
        return listOfNotNull(sorted.getOrNull(i - 1), sorted.getOrNull(i)).minByOrNull { kotlin.math.abs(key(it) - at) }
            ?.takeIf { kotlin.math.abs(key(it) - at) <= NEAR_MS }
    }
}
