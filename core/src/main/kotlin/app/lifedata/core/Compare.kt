package app.lifedata.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** An average day over a stretch of time. */
data class AverageDay(
    /** Days with something recorded. The one you're in counts for the part of it gone by. */
    val days: Double,
    /** By top-level category, for each of those days. */
    val ms: Map<Long, Long>,
    val walkedM: Double, val drivenM: Double,
    val places: Int, /** Places you'd never been to before. */ val newPlaces: Int,
)

data class ComparedCategory(val category: CategoryNode, val aMs: Long, val bMs: Long) {
    val deltaMs: Long get() = aMs - bMs
}

/** Puts any two stretches of time side by side, however long each is, by looking at an average day in each. */
class Compare(private val entries: List<TimeEntry>, private val trips: List<TripInfo>, private val tree: CategoryTree, private val days: LocalDays, private val now: Long) {
    private val firstVisit = HashMap<Long, Long>().also { first -> entries.forEach { e -> e.placeId?.let { first.merge(it, e.startMs, ::minOf) } } }

    /** Null when nothing was recorded in [range]. */
    fun average(range: PeriodRange): AverageDay? {
        val from = range.startMs(days); val to = minOf(range.endMs(days), now)
        if (to <= from) return null
        val mine = entries.filter { it.endMs > from && it.startMs < to }.sortedBy { it.startMs }
        // A week the phone was off isn't a week of nothing, so days with nothing recorded don't count.
        var count = 0.0; var i = 0; var reach = Long.MIN_VALUE
        var d = maxOf(range.start, mine.firstOrNull()?.let { days.date(it.startMs) } ?: return null)
        while (d < range.endExclusive) {
            val s = days.startOf(d); val e = days.startOf(d.plusDays(1))
            if (s >= to) break
            while (i < mine.size && mine[i].startMs < minOf(e, to)) { reach = maxOf(reach, mine[i].endMs); i++ }
            if (reach > s) count += (minOf(e, to) - s) / (e - s).toDouble()
            d = d.plusDays(1)
        }
        if (count <= 0) return null
        val roots = HashMap<Long, Long?>()
        val ms = HashMap<Long, Long>()
        for (e in mine) roots.getOrPut(e.categoryId) { tree.rootOf(e.categoryId)?.id }?.let { ms.merge(it, minOf(e.endMs, to) - maxOf(e.startMs, from), Long::plus) }
        // A trip that runs over the edge counts for the share of it inside.
        fun metres(vararg modes: TravelMode) = trips.filter { it.mode in modes && it.endMs > from && it.startMs < to }
            .sumOf { it.distanceM * (minOf(it.endMs, to) - maxOf(it.startMs, from)) / (it.endMs - it.startMs).coerceAtLeast(1) }
        val places = mine.mapNotNull { it.placeId }.toSet()
        return AverageDay(count, ms.mapValues { (it.value / count).toLong() },
            metres(TravelMode.WALKING, TravelMode.RUNNING) / count, metres(TravelMode.DRIVING) / count, places.size, places.count { firstVisit.getValue(it) >= from })
    }

    fun categories(a: AverageDay, b: AverageDay): List<ComparedCategory> =
        tree.roots().map { ComparedCategory(it, a.ms[it.id] ?: 0, b.ms[it.id] ?: 0) }.filter { maxOf(it.aMs, it.bMs) >= 60_000 }.sortedByDescending { it.aMs }

    companion object {
        /** Long enough to even out, short enough to still be about the change. */
        const val AROUND_DAYS = 56L

        fun length(r: PeriodRange): Long = ChronoUnit.DAYS.between(r.start, r.endExclusive)

        /** The same number of days, starting on the same date the year before. */
        fun yearBefore(r: PeriodRange): PeriodRange = r.start.minusYears(1).let { PeriodRange(it, it.plusDays(length(r))) }

        /** From [date] on, and as many days before it. */
        fun around(date: LocalDate, today: LocalDate): Pair<PeriodRange, PeriodRange> {
            val n = (ChronoUnit.DAYS.between(date, today) + 1).coerceIn(1, AROUND_DAYS)
            return PeriodRange(date, date.plusDays(n)) to PeriodRange(date.minusDays(n), date)
        }
    }
}
