package app.lifedata.core

/**
 * The parts of a period, and of the one before, that can fairly be set side by side: each day with
 * its counterpart, for the hours recorded on both. Without this, hours the phone was off for look
 * like less time spent, and a night with no sleep recorded looks like more time at home.
 */
class Matched(
    /** In time order. Each lasts as long as the one in the same place in [before]. */
    val now: List<Span>, val before: List<Span>,
    /** Left out because one period or the other has nothing recorded then. */ val unrecordedMs: Long,
    /** Left out because sleep was recorded that night in only one of them. */ val nights: Int,
) {
    val ms: Long = now.sumOf { it.ms }
    /** For a change per day. At least one, or an hour's difference would be made out to be a day's. */
    val days: Double get() = (ms / 86_400_000.0).coerceAtLeast(1.0)

    /** How much more [spans] cover now than before, or null when there's nothing to compare. */
    fun change(spans: List<Span>): Long? = if (ms <= 0) null else spans.sumOf { inside(it, now) - inside(it, before) }

    /** How much further [trips] went now than before. A trip that runs over an edge counts for the share of it inside. */
    fun changeM(trips: List<TripInfo>): Double? = if (ms <= 0) null else trips.sumOf {
        val s = Span(it.startMs, it.endMs)
        it.distanceM * (inside(s, now) - inside(s, before)) / s.ms.coerceAtLeast(1)
    }

    /** What the changes are measured against, as a sentence or two for under them. */
    fun words(names: PeriodNames, fmt: (Long) -> String): String {
        if (ms <= 0) return "Can't be compared with ${names.comparedWith}: no hours were recorded in both."
        val out = listOfNotNull(
            fmt(unrecordedMs).takeIf { unrecordedMs >= WORTH_SAYING_MS }?.let { "$it with nothing recorded in one or the other" },
            nights.takeIf { it > 0 }?.let { "$it ${if (it == 1) "night" else "nights"} with sleep recorded in only one" },
        )
        return "Compared with ${names.comparedWith}." + if (out.isEmpty()) "" else " Changes leave out ${out.joinToString(" and ")}."
    }

    private fun inside(s: Span, windows: List<Span>): Long = Spans.within(windows, s).sumOf { it.ms }

    companion object {
        private const val WORTH_SAYING_MS = 30 * 60_000L

        /** [asleep] is the sleep that [entries] show apart from Home, if they do. */
        fun of(cur: PeriodRange, prev: PeriodRange, untilMs: Long, entries: List<TimeEntry>, asleep: List<Asleep>, tree: CategoryTree, days: LocalDays): Matched {
            class DayPair(val now: Span, /** Add to a time now for the same time then. */ val shift: Long)
            val pairs = generateSequence(0L) { it + 1 }.map { cur.start.plusDays(it) to prev.start.plusDays(it) }
                .takeWhile { (c, p) -> c < cur.endExclusive && p < prev.endExclusive && days.startOf(c) < untilMs }
                .map { (c, p) ->
                    val s = days.startOf(c); val was = days.startOf(p)
                    DayPair(Span(s, s + minOf(minOf(days.startOf(c.plusDays(1)), untilMs) - s, days.startOf(p.plusDays(1)) - was)), was - s)
                }.toList()
            if (pairs.isEmpty()) return Matched(emptyList(), emptyList(), 0, 0)

            val from = prev.startMs(days); val to = minOf(cur.endMs(days), untilMs)
            val near = entries.filter { it.endMs > from && it.startMs < to }
            val recorded = near.spans { true }
            fun both(p: DayPair) = Spans.intersect(Spans.within(recorded, p.now), Spans.within(recorded, p.now.moved(p.shift)).map { it.moved(-p.shift) })

            // Asleep on one side and only Home on the other, on a night whose sleep the other doesn't have.
            val unsure = ArrayList<Span>(); var nights = 0
            if (asleep.isNotEmpty()) {
                val slept = near.spans { it.categoryId == Sleep.ID }
                val home = near.spans { it.categoryId != Sleep.ID && tree.isWithin(it.categoryId, CategoryTree.HOME_ID) }
                val byDay = asleep.groupBy { days.date(it.wokeMs) }
                // One day more, as the last evening's sleep belongs to the day after.
                for (i in 0L..pairs.size) {
                    val c = cur.start.plusDays(i); val p = prev.start.plusDays(i)
                    val a = byDay[c]; val b = byDay[p]
                    if ((a == null) == (b == null)) continue
                    val shift = days.startOf(p) - days.startOf(c)
                    val night = Spans.union((a ?: b!!).map { Span(it.startMs, it.endMs) })
                    val cut = night.flatMap { Spans.within(slept, it) }.flatMap { s -> Spans.within(home, s.moved(if (a != null) shift else -shift)).map { it.moved(if (a != null) -shift else 0) } }
                    val seen = cut.filter { s -> pairs.any { it.now.overlaps(s) } }
                    if (seen.isNotEmpty()) { nights++; unsure += seen }
                }
            }
            val cuts = Spans.union(unsure)

            val now = ArrayList<Span>(); val before = ArrayList<Span>(); var missing = 0L
            for (p in pairs) {
                val both = both(p)
                missing += p.now.ms - both.sumOf { it.ms }
                for (s in both.flatMap { Spans.subtract(it, Spans.within(cuts, it), minMs = 1) }) { now += s; before += s.moved(p.shift) }
            }
            return Matched(now, before, missing, nights)
        }

        private fun List<TimeEntry>.spans(which: (TimeEntry) -> Boolean) = Spans.union(filter(which).map { Span(it.startMs, it.endMs) })
        private fun Span.moved(ms: Long) = Span(startMs + ms, endMs + ms)
    }
}
