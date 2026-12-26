package app.lifedata.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

enum class Period { DAY, WEEK, MONTH, YEAR }

/** A stretch of time attributed to a category and (for visits) a place. */
data class TimeEntry(val startMs: Long, val endMs: Long, val categoryId: Long, val placeId: Long?)

data class PeriodRange(val start: LocalDate, val endExclusive: LocalDate) {
    fun startMs(days: LocalDays) = days.startOf(start)
    fun endMs(days: LocalDays) = days.startOf(endExclusive)
}

data class CategoryTotal(
    val category: CategoryNode,
    val ms: Long,
    /** All of the time recorded in the period before, up to the same point. */
    val previousMs: Long,
    /** The change over the hours recorded in both, so it isn't always [ms] less [previousMs]. Null when there are none. */
    val deltaMs: Long?,
)

/** One bar of a history chart: time spent, and visits that began, in one period. */
data class HistoryBar(val range: PeriodRange, val ms: Long, val visits: Int)

data class DrillPlace(val placeId: Long, val ms: Long, val visits: Int)

data class Drill(val groups: List<CategoryTotal>, val places: List<DrillPlace>, val travelMs: Long) {
    val totalMs: Long get() = groups.sumOf { it.ms } + places.sumOf { it.ms } + travelMs
}

/**
 * Rolls raw time entries up into day/week/month/year totals, compares them with the
 * previous period, and builds the history used by the "how it changed" charts.
 * Works at any level of the category tree, which is what powers drill-down.
 */
class Rollups(
    private val tree: CategoryTree,
    val days: LocalDays,
    private val weekStart: DayOfWeek = DayOfWeek.MONDAY,
    /** The sleep that's counted apart from Home in the entries this is given, if any is. */
    private val asleep: List<Asleep> = emptyList(),
) {
    fun rangeContaining(date: LocalDate, period: Period): PeriodRange = when (period) {
        Period.DAY -> PeriodRange(date, date.plusDays(1))
        Period.WEEK -> {
            val s = date.with(TemporalAdjusters.previousOrSame(weekStart))
            PeriodRange(s, s.plusWeeks(1))
        }
        Period.MONTH -> {
            val s = date.withDayOfMonth(1)
            PeriodRange(s, s.plusMonths(1))
        }
        Period.YEAR -> {
            val s = date.withDayOfYear(1)
            PeriodRange(s, s.plusYears(1))
        }
    }

    fun previous(range: PeriodRange, period: Period): PeriodRange =
        rangeContaining(range.start.minusDays(1), period)

    /** The day to look at to be [steps] periods after (or, below zero, before) the one [date] is in. */
    fun step(date: LocalDate, period: Period, steps: Long): LocalDate {
        val s = rangeContaining(date, period).start
        return when (period) { Period.DAY -> s.plusDays(steps); Period.WEEK -> s.plusWeeks(steps); Period.MONTH -> s.plusMonths(steps); Period.YEAR -> s.plusYears(steps) }
    }

    /** Milliseconds of [entry] that fall inside [range]. Entries crossing a boundary are split. */
    fun overlapMs(entry: TimeEntry, range: PeriodRange): Long {
        val s = maxOf(entry.startMs, range.startMs(days))
        val e = minOf(entry.endMs, range.endMs(days))
        return (e - s).coerceAtLeast(0)
    }

    /** What of the period [date] is in can fairly be compared with the one before. [entries] are all of them, whatever the category. */
    fun matched(entries: List<TimeEntry>, date: LocalDate, period: Period, upToMs: Long? = null): Matched {
        val cur = rangeContaining(date, period)
        return Matched.of(cur, previous(cur, period), upToMs ?: Long.MAX_VALUE, entries, asleep, tree, days)
    }

    /**
     * Totals for the children of [parentId] (or the top-level categories when null).
     * Time recorded against a deeper group counts toward the child that contains it.
     * [upTo] caps the current period at "now", and the previous period is capped at
     * the same offset so a part-finished week is compared fairly. The change is worked out over
     * [matched] only, so it's never about what was or wasn't recorded, or a month being longer.
     */
    fun totals(
        entries: List<TimeEntry>,
        date: LocalDate,
        period: Period,
        parentId: Long? = null,
        upToMs: Long? = null,
        matched: Matched = matched(entries, date, period, upToMs),
    ): List<CategoryTotal> {
        val cur = rangeContaining(date, period)
        val prev = previous(cur, period)
        val curEnd = upToMs?.coerceAtMost(cur.endMs(days)) ?: cur.endMs(days)
        val elapsed = curEnd - cur.startMs(days)
        val prevEnd = if (curEnd == cur.endMs(days)) prev.endMs(days) else (prev.startMs(days) + elapsed).coerceAtMost(prev.endMs(days))

        val nodes = if (parentId == null) tree.roots() else tree.childrenOf(parentId)
        return nodes.map { node ->
            val inNode = entries.filter { tree.isWithin(it.categoryId, node.id) }
            CategoryTotal(
                node,
                inNode.sumOf { clipMs(it, cur.startMs(days), curEnd) },
                inNode.sumOf { clipMs(it, prev.startMs(days), prevEnd) },
                matched.change(inNode.map { Span(it.startMs, it.endMs) }),
            )
        }.sortedByDescending { it.ms }
    }

    /**
     * One level of drill-down. Every bit of time in the category is counted once: in the group
     * that holds it, at a place filed directly here, or as travel (which has no place).
     */
    fun drill(entries: List<TimeEntry>, date: LocalDate, period: Period, categoryId: Long, upToMs: Long): Drill {
        val r = rangeContaining(date, period)
        val s = r.startMs(days); val e = minOf(upToMs, r.endMs(days))
        val here = entries.filter { it.categoryId == categoryId && clipMs(it, s, e) > 0 }
        val places = here.filter { it.placeId != null }.groupBy { it.placeId!! }
            .map { (id, v) -> DrillPlace(id, v.sumOf { clipMs(it, s, e) }, v.size) }.sortedByDescending { it.ms }
        return Drill(totals(entries, date, period, parentId = categoryId, upToMs = upToMs), places, here.filter { it.placeId == null }.sumOf { clipMs(it, s, e) })
    }

    /** The [count] periods up to and including the one [date] is in, oldest first, for any entries: a category's, a group's or a place's. */
    fun bars(mine: List<TimeEntry>, date: LocalDate, period: Period, count: Int): List<HistoryBar> =
        (count - 1 downTo 0).map { back ->
            val r = rangeContaining(step(date, period, -back.toLong()), period)
            val s = r.startMs(days); val e = r.endMs(days)
            HistoryBar(r, mine.sumOf { clipMs(it, s, e) }, mine.count { it.startMs in s until e })
        }

    /**
     * The usual [value] of a period, for the line above the chart: only the finished ones since
     * recording began ([firstMs]), because an empty bar from before then says nothing. Until one
     * has finished, it's the one under way.
     */
    fun average(bars: List<HistoryBar>, firstMs: Long?, now: Long, value: (HistoryBar) -> Double): Double {
        val recorded = bars.filter { firstMs != null && it.range.endMs(days) > firstMs && it.range.startMs(days) <= now }
        val whole = recorded.filter { it.range.startMs(days) >= firstMs!! && it.range.endMs(days) <= now }
        return (whole.ifEmpty { recorded }).map(value).average().takeIf { !it.isNaN() } ?: 0.0
    }

    private fun clipMs(e: TimeEntry, start: Long, end: Long) =
        (minOf(e.endMs, end) - maxOf(e.startMs, start)).coerceAtLeast(0)
}
