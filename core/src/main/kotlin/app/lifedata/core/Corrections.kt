package app.lifedata.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs

/** A stretch of time, in epoch ms. */
data class Span(val startMs: Long, val endMs: Long) {
    val ms: Long get() = endMs - startMs
    fun overlaps(o: Span) = startMs < o.endMs && endMs > o.startMs
}

object Spans {
    /**
     * What is left of [span] once [taken] is cut out. A span nothing touches comes back whole;
     * leftovers shorter than [minMs] are dropped, so a trimmed edge doesn't leave a sliver.
     */
    fun subtract(span: Span, taken: List<Span>, minMs: Long = 2 * 60_000L): List<Span> {
        val cuts = taken.filter { it.overlaps(span) }.sortedBy { it.startMs }
        if (cuts.isEmpty()) return listOf(span)
        val out = mutableListOf<Span>()
        var from = span.startMs
        for (c in cuts) {
            if (c.startMs > from) out += Span(from, c.startMs)
            from = maxOf(from, c.endMs)
        }
        if (from < span.endMs) out += Span(from, span.endMs)
        return out.filter { it.ms >= minMs }
    }

    /** The parts of [spans], which are in time order and don't overlap, that are inside [span]. */
    fun within(spans: List<Span>, span: Span): List<Span> {
        var i = spans.binarySearch { if (it.endMs <= span.startMs) -1 else 1 }.let { -it - 1 }
        val out = ArrayList<Span>()
        while (i < spans.size && spans[i].startMs < span.endMs) { out += Span(maxOf(spans[i].startMs, span.startMs), minOf(spans[i].endMs, span.endMs)); i++ }
        return out.filter { it.ms > 0 }
    }

    /** What [a] and [b] both cover, when each is in time order and doesn't overlap itself. */
    fun intersect(a: List<Span>, b: List<Span>): List<Span> = a.flatMap { within(b, it) }

    /** Overlapping and touching spans joined up, in time order. */
    fun union(spans: List<Span>): List<Span> {
        val out = ArrayList<Span>()
        for (s in spans.filter { it.ms > 0 }.sortedBy { it.startMs }) {
            val last = out.lastOrNull()
            if (last != null && s.startMs <= last.endMs) out[out.lastIndex] = last.copy(endMs = maxOf(last.endMs, s.endMs)) else out += s
        }
        return out
    }
}

/** Time already accounted for, so an import only fills in what's missing. */
class Covered(spans: List<Span> = emptyList()) {
    private val byStart = java.util.TreeMap<Long, Long>()
    init { Spans.union(spans).forEach { byStart[it.startMs] = it.endMs } }

    private fun touching(s: Span): List<Span> {
        val from = byStart.floorKey(s.startMs) ?: s.startMs
        return byStart.subMap(from, true, s.endMs, true).map { Span(it.key, it.value) }.filter { it.endMs >= s.startMs }
    }

    fun add(s: Span) {
        if (s.ms <= 0) return
        val near = touching(s)
        near.forEach { byStart.remove(it.startMs) }
        byStart[minOf(s.startMs, near.minOfOrNull { it.startMs } ?: s.startMs)] = maxOf(s.endMs, near.maxOfOrNull { it.endMs } ?: s.endMs)
    }

    /** The parts of [s] not covered yet. */
    fun free(s: Span): List<Span> = Spans.subtract(s, touching(s))
    fun coveredMs(s: Span): Long = touching(s).sumOf { (minOf(it.endMs, s.endMs) - maxOf(it.startMs, s.startMs)).coerceAtLeast(0) }
}

/**
 * A stretch of time detection must leave alone: a visit you corrected, or one you deleted.
 * An open edge is one you didn't set yourself, so it still follows what is detected. That is
 * how a visit you reclassify while you're there keeps counting until you leave.
 */
data class Held(val id: Long, val span: Span, val startOpen: Boolean, val endOpen: Boolean)

object Corrections {
    /** Two edges this close are the same arrival or departure, seen slightly differently. */
    private const val SAME_EDGE_MS = 10 * 60_000L

    /**
     * Moves the open edges of [held] to the edges of the detected stay each one belongs to,
     * never into another held span. A held span swallowed whole by a much longer stay is left as
     * it is: it was a separate visit when you corrected it, and mustn't take over the longer one.
     */
    fun follow(held: List<Held>, detected: List<Span>): List<Held> {
        val out = held.sortedBy { it.span.startMs }.toMutableList()
        for (i in out.indices) {
            val h = out[i]
            if (!h.startOpen && !h.endOpen) continue
            var (start, end) = h.span
            val stay = detected.filter { it.overlaps(h.span) }
                .maxByOrNull { minOf(it.endMs, end) - maxOf(it.startMs, start) } ?: continue
            val sameStart = stay.startMs >= start - SAME_EDGE_MS
            val sameEnd = stay.endMs <= end + SAME_EDGE_MS
            val others = out.filterIndexed { k, _ -> k != i }.map { it.span }
            if (h.endOpen && stay.endMs > end && (sameStart || !h.startOpen)) {
                val next = others.filter { it.startMs >= end }.minOfOrNull { it.startMs } ?: Long.MAX_VALUE
                end = minOf(stay.endMs, next)
            }
            if (h.startOpen && stay.startMs < start && (sameEnd || !h.endOpen)) {
                val prev = others.filter { it.endMs <= start }.maxOfOrNull { it.endMs } ?: Long.MIN_VALUE
                start = maxOf(stay.startMs, prev)
            }
            // The last few minutes saved while you were still there can turn out to be you walking off.
            if (h.endOpen && end - stay.endMs in 1..SAME_EDGE_MS && stay.endMs > start) end = stay.endMs
            if (h.startOpen && stay.startMs - start in 1..SAME_EDGE_MS && stay.startMs < end) start = stay.startMs
            out[i] = h.copy(span = Span(start, end))
        }
        return out
    }
}

/** Turns the clock times picked in the edit dialogs back into exact moments. */
object VisitTimes {
    private const val DAY_MS = 24 * 3_600_000L
    private fun ms(d: LocalDate, t: LocalTime, zone: ZoneId) = d.atTime(t).atZone(zone).toInstant().toEpochMilli()
    private fun time(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone).toLocalTime()
    private fun date(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    private fun same(ms: Long, t: LocalTime, zone: ZoneId) = time(ms, zone).let { it.hour == t.hour && it.minute == t.minute }

    /** The first time the clock shows [t] after [afterMs]. */
    fun firstAfter(afterMs: Long, t: LocalTime, zone: ZoneId): Long {
        val d = date(afterMs, zone)
        return ms(d, t, zone).takeIf { it > afterMs } ?: ms(d.plusDays(1), t, zone)
    }

    /**
     * New start and end for a visit, whichever day it is being looked at from. A time left as it
     * was keeps its exact value. A changed start is the one nearest the old start; a changed end
     * is the first after the start (for a stay of a day or more, on the day it ended).
     */
    fun edited(startMs: Long, endMs: Long, start: LocalTime, end: LocalTime, zone: ZoneId): Span {
        val s = if (same(startMs, start, zone)) startMs else {
            val d = date(startMs, zone)
            listOf(d, d.minusDays(1), d.plusDays(1)).map { ms(it, start, zone) }.minBy { abs(it - startMs) }
        }
        val keepEnd = same(endMs, end, zone) && endMs > s
        val e = when {
            keepEnd -> endMs
            endMs - startMs >= DAY_MS -> ms(date(endMs, zone), end, zone).takeIf { it > s } ?: firstAfter(s, end, zone)
            else -> firstAfter(s, end, zone)
        }
        return Span(s, e)
    }

    /** Times for a new visit that starts on [day]; an end before the start is the next morning. */
    fun added(day: LocalDate, start: LocalTime, end: LocalTime, zone: ZoneId): Span =
        ms(day, start, zone).let { Span(it, firstAfter(it, end, zone)) }
}
