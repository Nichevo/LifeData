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
     * If you're still where you were, or the phone was only quiet, nothing is cut.
     */
    fun split(points: List<GeoPoint>, outages: List<Span>): List<List<GeoPoint>> {
        if (outages.isEmpty() || points.size < 2) return listOf(points)
        val sorted = points.sortedBy { it.timeMs }
        val out = ArrayList<List<GeoPoint>>()
        var from = 0
        for (i in 1 until sorted.size) {
            val a = sorted[i - 1]; val b = sorted[i]
            if (b.timeMs - a.timeMs < OUTAGE_MS || Geo.distanceM(a, b) < MOVED_M) continue
            val off = outages.sumOf { (minOf(it.endMs, b.timeMs) - maxOf(it.startMs, a.timeMs)).coerceAtLeast(0) }
            if (off >= OUTAGE_MS) { out += sorted.subList(from, i); from = i }
        }
        out += sorted.subList(from, sorted.size)
        return out
    }
}
