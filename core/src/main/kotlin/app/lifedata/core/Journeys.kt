package app.lifedata.core

import kotlin.math.abs

/** One way of travelling within a journey. */
data class JourneyLeg(val span: Span, val mode: TravelMode, val distanceM: Double, val tripId: Long = 0)

/** Time between two legs: at a place LifeData knows (a station, say), or simply a few minutes nobody recorded. */
data class JourneyWait(val span: Span, val placeId: Long? = null, val visitId: Long? = null)

/** Everything from leaving one place to arriving at the next, door to door. Most have a single leg. */
data class Journey(val fromId: Long?, val toId: Long?, val legs: List<JourneyLeg>, val waits: List<JourneyWait>) {
    val span: Span = Span(legs.first().span.startMs, legs.last().span.endMs)
    val distanceM: Double get() = legs.sumOf { it.distanceM }
    val movingMs: Long get() = legs.sumOf { it.span.ms }
    val waitingMs: Long get() = span.ms - movingMs
    val hasLegs: Boolean get() = legs.size > 1
    /** What took you furthest: a train ride with a walk at each end is a train journey. */
    val mode: TravelMode get() = legs.groupBy { it.mode }.maxBy { (_, l) -> l.sumOf { it.distanceM } }.key
}

/** A visit, with what says whether it could only have been a wait between two legs. */
data class JourneyStay(
    val id: Long, val span: Span, val placeId: Long,
    /** Nothing says you went there for its own sake: it isn't filed as anything, or only as Travel. */
    val couldBeWait: Boolean,
    /** A station, stop, airport or car park. */
    val hub: Boolean = false,
    /** You added it yourself or wrote about it, so it meant something. */
    val yours: Boolean = false,
)

/** What you've said about the time between two trips: one journey, or two. */
data class JourneyMark(val span: Span, val together: Boolean)

object Journeys {
    private const val WAIT_MS = 15 * 60_000L
    private const val HUB_WAIT_MS = 90 * 60_000L
    private const val FLIGHT_WAIT_MS = 5 * 3_600_000L
    /** The longest stop you can call a wait yourself. */
    const val MAX_WAIT_MS = 12 * 3_600_000L
    /** Trips this far apart with nothing between them don't belong together. The same limit as for showing a gap. */
    private const val SEAM_MS = Gaps.MIN_MS
    private const val SAME_MS = 90_000L
    private const val TOUCHING_MS = 60_000L
    private const val NEAR_MS = 10 * 60_000L

    /** Whether what you said about [mark] is about the time [between] two trips. Detection can shift it a little. */
    fun about(mark: Span, between: Span) = mark.startMs - SAME_MS <= between.endMs && mark.endMs + SAME_MS >= between.startMs

    /** Every trip, joined to the ones before and after it where you only changed how you were travelling. In time order. */
    fun of(stays: List<JourneyStay>, trips: List<JourneyLeg>, marks: List<JourneyMark> = emptyList()): List<Journey> {
        val visits = stays.filter { it.span.ms > 0 }.sortedBy { it.span.startMs }
        val ends = visits.sortedBy { it.span.endMs }
        val out = ArrayList<Journey>()
        var legs = ArrayList<JourneyLeg>(); var waits = ArrayList<JourneyWait>()
        fun close() {
            if (legs.isEmpty()) return
            val from = legs.first().span.startMs; val to = legs.last().span.endMs
            out += Journey(nearest(ends, from) { it.span.endMs }?.placeId, nearest(visits, to) { it.span.startMs }?.placeId, legs, waits)
            legs = ArrayList(); waits = ArrayList()
        }
        var next = 0 // the first visit that could still matter
        for (t in trips.filter { it.span.ms > 0 }.sortedBy { it.span.startMs }) {
            val last = legs.lastOrNull()
            if (last != null) {
                val between = Span(last.span.endMs, t.span.startMs)
                while (next < visits.size && visits[next].span.endMs <= last.span.startMs) next++
                // A stop you added in the middle of a drive is a real one.
                val here = generateSequence(next) { it + 1 }.takeWhile { it < visits.size && visits[it].span.startMs < t.span.endMs - SAME_MS }
                    .map { visits[it] }.filter { it.span.endMs > last.span.startMs + SAME_MS }.toList()
                if (joins(last, t, between, here, marks)) {
                    here.singleOrNull()?.let { waits += JourneyWait(Span(maxOf(it.span.startMs, between.startMs), minOf(it.span.endMs, between.endMs)), it.placeId, it.id) }
                        ?: run { if (between.ms >= 60_000L) waits += JourneyWait(between) }
                } else close()
            }
            legs += t
        }
        close()
        return out
    }

    private fun joins(a: JourneyLeg, b: JourneyLeg, between: Span, stays: List<JourneyStay>, marks: List<JourneyMark>): Boolean {
        if (between.ms < -SAME_MS || stays.size > 1) return false
        val stay = stays.singleOrNull()
        if (stay != null && (stay.span.startMs < between.startMs - SAME_MS || stay.span.endMs > between.endMs + SAME_MS)) return false
        if (between.ms - (stay?.span?.ms ?: 0) > SEAM_MS) return false
        marks.lastOrNull { about(it.span, between) }?.let { return it.together }
        // One drive can be in two pieces when the mileage app only caught part of it. After a real stop there's a gap.
        if (stay == null) return a.mode != b.mode || between.ms <= TOUCHING_MS
        if (a.mode == b.mode) return false
        if (stay.yours || !(stay.couldBeWait || stay.hub)) return false
        val flying = a.mode == TravelMode.FLYING || b.mode == TravelMode.FLYING
        return stay.span.ms <= if (flying) FLIGHT_WAIT_MS else if (stay.hub) HUB_WAIT_MS else WAIT_MS
    }

    private fun nearest(sorted: List<JourneyStay>, at: Long, key: (JourneyStay) -> Long): JourneyStay? {
        val i = sorted.binarySearchBy(at) { key(it) }.let { if (it < 0) -it - 1 else it }
        return listOfNotNull(sorted.getOrNull(i - 1), sorted.getOrNull(i)).minByOrNull { abs(key(it) - at) }?.takeIf { abs(key(it) - at) <= NEAR_MS }
    }
}
