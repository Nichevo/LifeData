package app.lifedata.core

import java.time.DayOfWeek

/** A journey you repeat, from one place to another, door to door. Oldest run first. */
data class Route(val fromId: Long, val toId: Long, val runs: List<Journey>, private val days: LocalDays) {
    private val times = runs.map { it.span.ms }.sorted()
    /** The middle time, so one bad day doesn't shift it. */
    val usualMs: Long = times[times.size / 2]
    val bestMs: Long = times.first()
    val worstMs: Long = times.last()
    /** How you usually make it. */
    val mode: TravelMode = runs.groupingBy { it.mode }.eachCount().maxBy { it.value }.key

    private fun usual(some: List<Journey>) = some.map { it.span.ms }.sorted().let { it[it.size / 2] }

    /** The run that took the middle time, to stand for the others. */
    data class Way(val mode: TravelMode, val runs: Int, val typical: Journey)

    /** Each way you've made it at least twice, the most used first. */
    val ways: List<Way> = runs.groupBy { it.mode }.filterValues { it.size >= MIN_GROUP }
        .map { (m, v) -> Way(m, v.size, v.sortedBy { it.span.ms }[v.size / 2]) }.sortedByDescending { it.runs }

    /** Usual time by the half hour you left in (minutes since midnight), where there are enough runs to say. */
    val byDeparture: List<Pair<Int, Long>> = runs.groupBy { r -> days.at(r.span.startMs).let { (it.hour * 60 + it.minute) / 30 * 30 } }
        .filterValues { it.size >= MIN_GROUP }.map { (k, v) -> k to usual(v) }.sortedBy { it.first }

    val byWeekday: Map<DayOfWeek, Long> = runs.groupBy { days.at(it.span.startMs).dayOfWeek }
        .filterValues { it.size >= MIN_GROUP }.mapValues { usual(it.value) }

    private companion object { const val MIN_GROUP = 2 }
}

/** Groups repeated journeys by where they start and end. */
object Routes {
    const val MIN_RUNS = 4

    /** Of [journeys], those from [sinceMs] onwards. Most repeated first. */
    fun of(journeys: List<Journey>, sinceMs: Long, days: LocalDays): List<Route> =
        journeys.filter { it.span.startMs >= sinceMs && it.fromId != null && it.toId != null && it.fromId != it.toId }
            .groupBy { it.fromId!! to it.toId!! }.filterValues { it.size >= MIN_RUNS }
            .map { (k, v) -> Route(k.first, k.second, v.sortedBy { it.span.startMs }, days) }.sortedByDescending { it.runs.size }
}
