package app.lifedata.core

import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What one day's square in the day grid shows. */
data class DaySquare(val date: LocalDate, val categoryId: Long?, val away: Boolean)

/** One stretch of a day, as fractions of it (0 = midnight, 1 = the next midnight). */
data class DaySlice(val from: Float, val to: Float, val categoryId: Long)

/** The quick look at a day you get by tapping its square. */
data class DayPeek(val slices: List<DaySlice>, val awayMs: Long, val distanceM: Double, val places: Int, val newPlaces: Int)

/**
 * Short descriptions of single days: the line under the date on Today, the coloured squares of
 * the day grid, and the peek at a tapped day.
 */
class DayGlance(
    entries: List<TimeEntry>,
    private val trips: List<TripInfo>,
    private val placeNames: Map<Long, String>,
    private val tree: CategoryTree,
    private val days: LocalDays,
    private val now: Long,
    /** [entries] with the time you worked from home as Work. Then [tree] has From home in it too. */
    counted: List<TimeEntry> = entries,
) {
    private val entries = entries.tidy()
    private val counted = if (counted === entries) this.entries else counted.tidy()
    private val roots = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    private val byDay by lazy { byDay(this.entries) }
    private val countedByDay by lazy { if (this.counted === this.entries) byDay else byDay(this.counted) }
    private fun List<TimeEntry>.tidy() = filter { it.endMs > it.startMs }.sortedBy { it.startMs }
    private fun byDay(entries: List<TimeEntry>): Map<LocalDate, List<TimeEntry>> {
        val out = HashMap<LocalDate, MutableList<TimeEntry>>()
        for (e in entries) {
            var d = date(e.startMs)
            val last = date(e.endMs - 1)
            while (!d.isAfter(last)) { out.getOrPut(d) { mutableListOf() } += e; d = d.plusDays(1) }
        }
        return out
    }
    private val firstSeen: Map<Long, Long> by lazy {
        val out = HashMap<Long, Long>()
        for (e in this.entries) e.placeId?.let { out.putIfAbsent(it, e.startMs) }
        out
    }
    private val hasHome by lazy { this.entries.any { isHome(it) } }

    private fun date(ms: Long) = days.date(ms)
    private fun start(d: LocalDate) = days.startOf(d)
    private fun at(d: LocalDate, hour: Int) = days.at(d, LocalTime.of(hour, 0))
    private fun clip(s: Long, e: Long, from: Long, to: Long) = (minOf(e, to) - maxOf(s, from)).coerceAtLeast(0)
    private fun root(e: TimeEntry): Long =
        if (e.placeId == null) CategoryTree.TRAVEL_ID else roots.getOrPut(e.categoryId) { tree.rootOf(e.categoryId)?.id ?: CategoryTree.OTHER_ID }
    private fun isHome(e: TimeEntry) = e.placeId != null && root(e) == InsightEngine.HOME

    /**
     * What a day was mostly about. Judged on waking hours (7 am to 9 pm), because by the full 24
     * hours nearly every day would be "home". Away means the day was recorded but never at home.
     */
    fun square(d: LocalDate): DaySquare {
        val list = byDay[d].orEmpty()
        val s = start(d); val t = start(d.plusDays(1))
        val recorded = list.sumOf { clip(it.startMs, it.endMs, s, t) }
        if (recorded < MIN_RECORDED_MS) return DaySquare(d, null, false)
        if (hasHome && recorded >= AWAY_RECORDED_MS && list.none { isHome(it) }) return DaySquare(d, null, true)
        fun top(from: Long, to: Long) = countedByDay[d].orEmpty().groupBy { root(it) }
            .mapValues { (_, v) -> v.sumOf { clip(it.startMs, it.endMs, from, to) } }
            .filterValues { it > 0 }.maxByOrNull { it.value }?.key
        return DaySquare(d, top(at(d, WAKING_FROM), at(d, WAKING_TO)) ?: top(s, t), false)
    }

    /** Squares for every day from [from] up to, not including, [to]. */
    fun squares(from: LocalDate, to: LocalDate): Map<LocalDate, DaySquare> =
        generateSequence(from) { it.plusDays(1) }.takeWhile { it.isBefore(to) }.associateWith { square(it) }

    fun slices(d: LocalDate): List<DaySlice> {
        val s = start(d); val t = start(d.plusDays(1)); val len = (t - s).toFloat()
        return countedByDay[d].orEmpty().map {
            DaySlice((maxOf(it.startMs, s) - s) / len, (minOf(it.endMs, t) - s) / len, root(it))
        }
    }

    fun peek(d: LocalDate): DayPeek {
        val s = start(d); val t = start(d.plusDays(1))
        val list = byDay[d].orEmpty()
        val ids = list.mapNotNull { it.placeId }.distinct()
        return DayPeek(
            slices(d), list.filter { !isHome(it) }.sumOf { clip(it.startMs, it.endMs, s, t) },
            tripsOn(s, t).sumOf { it.distanceM }, ids.size, ids.count { firstSeen.getValue(it) in s until t },
        )
    }

    private fun tripsOn(s: Long, t: Long) = trips.filter { it.startMs in s until t }

    /** e.g. "8h 24m at work, 2 walks (3.1 km). Home by 5:40 pm." Null when there's nothing to say. */
    fun headline(d: LocalDate): String? {
        val s = start(d); val t = start(d.plusDays(1))
        val list = byDay[d].orEmpty()
        if (list.isEmpty()) return null
        val out = list.filter { it.placeId != null && !isHome(it) }
        val workMs = out.filter { root(it) == InsightEngine.WORK }.sumOf { clip(it.startMs, it.endMs, s, t) }
        val parts = mutableListOf<String>()
        if (workMs >= MENTION_MS) parts += "${InsightEngine.fmtDur(workMs)} at work"
        else out.groupBy { it.placeId!! }.mapValues { (_, v) -> v.sumOf { clip(it.startMs, it.endMs, s, t) } }
            .maxByOrNull { it.value }?.takeIf { it.value >= MENTION_MS }
            ?.let { (id, ms) -> parts += "${InsightEngine.fmtDur(ms)} at ${placeNames[id] ?: "a place"}" }
        val fromHome = countedByDay[d].orEmpty().filter { it.categoryId == HomeWork.ID }.sumOf { clip(it.startMs, minOf(it.endMs, now), s, t) }
        if (fromHome >= MENTION_MS) parts += "${InsightEngine.fmtDur(fromHome)} working from home"
        val walks = tripsOn(s, t).filter { it.mode == TravelMode.WALKING || it.mode == TravelMode.RUNNING }
        if (walks.isNotEmpty()) {
            val km = walks.sumOf { it.distanceM } / 1000
            parts += "${walks.size} ${if (walks.size == 1) "walk" else "walks"} (%.1f km)".format(Locale.ROOT, km)
        }
        val last = list.maxBy { it.endMs }
        val arrived = last.startMs.takeIf { isHome(last) && it >= at(d, 12) && list.any { e -> !isHome(e) } }
        if (parts.isEmpty() && arrived == null) {
            return if (list.all { isHome(it) }) (if (t > now) "At home so far." else "At home all day.") else null
        }
        val home = arrived?.let { "Home by ${clock.format(days.at(it)).lowercase()}." }
        return listOfNotNull(parts.takeIf { it.isNotEmpty() }?.joinToString(", ", postfix = "."), home).joinToString(" ")
    }

    companion object {
        const val WAKING_FROM = 7
        const val WAKING_TO = 21
        private const val MIN_RECORDED_MS = 3_600_000L
        private const val AWAY_RECORDED_MS = 6 * 3_600_000L
        private const val MENTION_MS = 15 * 60_000L
        private val clock = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

        /** Total time covered by [spans], counting overlaps once (two apps can log the same sleep). */
        fun unionMs(spans: List<Pair<Long, Long>>): Long {
            var total = 0L; var end = Long.MIN_VALUE
            for ((s, e) in spans.sortedBy { it.first }) {
                if (e <= end) continue
                total += (e - maxOf(s, end)).coerceAtLeast(0)
                end = e
            }
            return total
        }
    }
}
