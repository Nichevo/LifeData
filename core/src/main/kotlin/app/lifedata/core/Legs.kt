package app.lifedata.core

/** Finds where a journey changes from walking to riding, so a walk to the car and the drive after it are two trips. */
object Legs {
    /** Anything smaller stays part of the leg next to it. */
    const val MIN_MS = 3 * 60_000L
    const val MIN_M = 100.0
    /** Nobody walks faster than this for long, and nothing worth calling a ride is slower. */
    private const val WALK_MPS = 2.5
    private const val FAST_MPS = 3.5
    private const val FAST_M = 30.0
    /** The phone notices a change of activity up to this long before or after it happened. */
    private const val LAG_MS = 4 * 60_000L

    private data class Leg(val span: Span, val onFoot: Boolean)

    private fun onFoot(m: TravelMode?): Boolean? = when (m) {
        null, TravelMode.STILL, TravelMode.UNKNOWN -> null
        TravelMode.WALKING, TravelMode.RUNNING -> true
        else -> false
    }

    /**
     * [span] cut where you got on or off something. [events] are the phone's activity changes, each
     * lasting until the next, in time order. They say that it changed; the speed between fixes says
     * exactly when, and has to agree. Without them the journey stays whole: slow traffic looks like a walk.
     */
    fun split(span: Span, points: List<GeoPoint>, events: List<Pair<Long, TravelMode?>>): List<Span> {
        // Standing still says nothing: on a platform it's part of the walk, in a queue of traffic part of the drive.
        val changes = events.filter { it.first < span.endMs }.mapNotNull { (at, m) -> onFoot(m)?.let { maxOf(at, span.startMs) to it } }
        if (changes.map { it.second }.distinct().size < 2 || points.size < 3) return listOf(span)
        var legs = merged(changes.mapIndexed { i, (at, foot) -> Leg(Span(if (i == 0) span.startMs else at, changes.getOrNull(i + 1)?.first ?: span.endMs), foot) }.filter { it.span.ms > 0 })
        val steps = points.zipWithNext().filter { (a, b) -> b.timeMs > a.timeMs }
        val fast = steps.filter { (a, b) -> Geo.distanceM(a, b).let { it >= FAST_M && it / ((b.timeMs - a.timeMs) / 1000.0) > FAST_MPS } }
            .map { (a, b) -> Span(a.timeMs, b.timeMs) }
        for (i in 1 until legs.size) {
            val at = legs[i].span.startMs
            val near = Span(maxOf(legs[i - 1].span.startMs, at - LAG_MS), minOf(legs[i].span.endMs, at + LAG_MS))
            val rides = fast.filter { it.overlaps(near) }
            val edge = if (legs[i].onFoot) rides.maxOfOrNull { minOf(it.endMs, near.endMs) } else rides.minOfOrNull { maxOf(it.startMs, near.startMs) }
            if (edge == null || edge == at) continue
            legs = legs.toMutableList().also { it[i - 1] = legs[i - 1].copy(span = legs[i - 1].span.copy(endMs = edge)); it[i] = legs[i].copy(span = legs[i].span.copy(startMs = edge)) }
        }
        legs = merged(legs.filter { it.span.ms > 0 })
        // What's too short, or moved at the wrong speed for what it's meant to be, goes with what's around it.
        while (legs.size > 1) {
            val wrong = legs.filterNot { fits(it, points) }.minByOrNull { it.span.ms } ?: break
            legs = merged(legs.map { if (it == wrong) it.copy(onFoot = !it.onFoot) else it })
        }
        return legs.map { it.span }
    }

    private fun fits(l: Leg, points: List<GeoPoint>): Boolean {
        val m = Geo.pathLengthM(points, l.span)
        if (l.span.ms < MIN_MS || m < MIN_M) return false
        return (m / (l.span.ms / 1000.0) <= WALK_MPS) == l.onFoot
    }

    private fun merged(legs: List<Leg>): List<Leg> {
        val out = ArrayList<Leg>()
        for (l in legs) {
            val last = out.lastOrNull()
            if (last != null && last.onFoot == l.onFoot) out[out.lastIndex] = last.copy(span = Span(last.span.startMs, l.span.endMs)) else out += l
        }
        return out
    }
}
