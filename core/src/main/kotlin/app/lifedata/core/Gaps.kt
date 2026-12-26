package app.lifedata.core

/** Finds time with nothing recorded, so a stopped recorder can't be mistaken for a quiet day. */
object Gaps {
    /** Shorter holes are just the seams between visits and trips. */
    const val MIN_MS = 15 * 60_000L
    private const val OUTAGE_MS = 20 * 60_000L
    private const val MOVED_M = 300.0

    /**
     * The holes between [recorded] visits and trips from [fromMs] to [toMs]. Time before anything
     * was ever recorded ([firstMs]) isn't a gap.
     */
    fun of(recorded: List<Span>, fromMs: Long, toMs: Long, firstMs: Long): List<Span> {
        val whole = Span(maxOf(fromMs, firstMs), toMs)
        if (whole.ms <= 0) return emptyList()
        return Spans.subtract(whole, Spans.union(recorded), MIN_MS).filter { it.ms >= MIN_MS }
    }

    /**
     * Cuts the fixes where the recorder was off and you turned up somewhere else afterwards.
     * Nobody knows when you left, so neither the place nor the journey should claim that time.
     * If you're still where you were, or the phone was only quiet, nothing is cut. Time you
     * [paused] is always cut out, wherever you were afterwards.
     */
    fun split(points: List<GeoPoint>, outages: List<Span>, paused: List<Span> = emptyList()): List<List<GeoPoint>> {
        if (outages.isEmpty() && paused.isEmpty() || points.size < 2) return listOf(points)
        val sorted = points.sortedBy { it.timeMs }
        val out = ArrayList<List<GeoPoint>>()
        var from = 0
        for (i in 1 until sorted.size) {
            val a = sorted[i - 1]; val b = sorted[i]
            if (paused.any { it.ms >= MIN_MS && it.startMs < b.timeMs && it.endMs > a.timeMs }) { out += sorted.subList(from, i); from = i; continue }
            if (b.timeMs - a.timeMs < OUTAGE_MS || Geo.distanceM(a, b) < MOVED_M) continue
            val off = outages.sumOf { (minOf(it.endMs, b.timeMs) - maxOf(it.startMs, a.timeMs)).coerceAtLeast(0) }
            if (off >= OUTAGE_MS) { out += sorted.subList(from, i); from = i }
        }
        out += sorted.subList(from, sorted.size)
        return out
    }

    /** A hole cut into the parts you [paused] (true) and the rest. Slivers too short to be a gap go with the pause beside them. */
    fun byPause(hole: Span, paused: List<Span>): List<Pair<Span, Boolean>> {
        val out = ArrayList<Pair<Span, Boolean>>()
        var at = hole.startMs
        for (p in Spans.union(paused).filter { it.ms >= MIN_MS && it.overlaps(hole) }) {
            val from = if (p.startMs - at < MIN_MS) at else p.startMs
            if (from > at) out += Span(at, from) to false
            val to = if (hole.endMs - p.endMs < MIN_MS) hole.endMs else p.endMs
            if (to > from) out += Span(from, to) to true
            at = maxOf(at, to)
        }
        if (at < hole.endMs) out += Span(at, hole.endMs) to false
        return out
    }
}
