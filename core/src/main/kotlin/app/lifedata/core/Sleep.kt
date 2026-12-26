package app.lifedata.core

import java.time.LocalDate

/** Time asleep, without a break. A night is one or more of these, all with the same [wokeMs], when you got up. */
data class Asleep(val startMs: Long, val endMs: Long, val wokeMs: Long)

/** Shows time asleep apart from the rest of the time at home. */
object Sleep {
    /** Not a group you can file places in, so it's never saved, and no saved group can have the same id. */
    const val ID = -1L
    val NODE = CategoryNode(ID, "Asleep", null, 0xFF24386F)

    /** [tree] with Asleep above your own groups. */
    fun tree(tree: CategoryTree): CategoryTree = CategoryTree(listOf(NODE) + tree.byId.values)

    /** A sleep as a watch or phone recorded it, and the parts of it you were asleep for. */
    data class Session(val span: Span, val asleep: List<Span>)

    /** What to keep of [sessions]. A watch and a phone that recorded the same night make one night, not two. */
    fun nights(sessions: List<Session>): List<Asleep> {
        val out = mutableListOf<Asleep>()
        var end = Long.MIN_VALUE; var parts = mutableListOf<Span>()
        fun close() { Spans.union(parts.filter { it.ms > 0 }).mapTo(out) { Asleep(it.startMs, it.endMs, end) }; parts = mutableListOf() }
        for (s in sessions.sortedBy { it.span.startMs }) {
            if (s.span.startMs >= end) { close(); end = s.span.endMs }
            end = maxOf(end, s.span.endMs); parts += s.asleep
        }
        close()
        return out
    }

    /**
     * [entries] with sleep at home taken out of Home and counted as Asleep. Sleeping anywhere else
     * stays with the place: a night at a hotel says more about the hotel. A visit comes back in
     * pieces, so count visits from the entries themselves, never from these.
     */
    fun split(entries: List<TimeEntry>, asleep: List<Asleep>, tree: CategoryTree): List<TimeEntry> {
        if (asleep.isEmpty()) return entries
        val sleeps = Spans.union(asleep.map { Span(it.startMs, it.endMs) })
        val home = tree.byId.keys.filterTo(HashSet()) { tree.isWithin(it, CategoryTree.HOME_ID) }
        return entries.flatMap { e ->
            if (e.placeId == null || e.categoryId !in home) return@flatMap listOf(e)
            // The first sleep that ends after this begins.
            var i = sleeps.binarySearch { if (it.endMs <= e.startMs) -1 else 1 }.let { -it - 1 }
            if (i >= sleeps.size || sleeps[i].startMs >= e.endMs) return@flatMap listOf(e)
            val out = mutableListOf<TimeEntry>()
            var at = e.startMs
            while (i < sleeps.size && sleeps[i].startMs < e.endMs) {
                val from = maxOf(sleeps[i].startMs, at); val to = minOf(sleeps[i].endMs, e.endMs)
                if (from > at) out += e.copy(startMs = at, endMs = from)
                if (to > from) out += e.copy(startMs = from, endMs = to, categoryId = ID)
                at = maxOf(at, to); i++
            }
            if (e.endMs > at) out += e.copy(startMs = at)
            out
        }
    }

    /** How long you slept, wherever it was, by the day you woke up on. */
    fun byDay(asleep: List<Asleep>, days: LocalDays): Map<LocalDate, Long> =
        asleep.groupBy { it.wokeMs }.entries.groupBy({ days.date(it.key) }, { (_, parts) -> parts.sumOf { it.endMs - it.startMs } }).mapValues { it.value.sum() }

    /** The average night in [range], over the nights that were recorded, or null if none was. */
    fun average(byDay: Map<LocalDate, Long>, range: PeriodRange): Long? =
        byDay.filterKeys { it >= range.start && it < range.endExclusive }.values.takeIf { it.isNotEmpty() }?.average()?.toLong()

    /** When you woke on [date], and when you went to sleep that evening, where they're known. */
    fun edges(asleep: List<Asleep>, days: LocalDays, date: LocalDate): Pair<Long?, Long?> {
        val from = days.startOf(date); val to = days.startOf(date.plusDays(1))
        val nights = asleep.groupBy { it.wokeMs }
        val woke = nights.filterValues { p -> p.minOf { it.startMs } <= from + 6 * 3_600_000L }.keys.filter { it in from until to }.maxOrNull()
        val slept = nights.filterKeys { it >= to }.values.map { p -> p.minOf { it.startMs } }.filter { it in from until to }.minOrNull()
        return woke to slept
    }
}
