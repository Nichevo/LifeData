package app.lifedata.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MatchedTest {
    private val zone = ZoneId.of("Pacific/Auckland")
    private val days = LocalDays(zone)
    private val tree = CategoryTree(CategoryTree.DEFAULTS)
    private val hour = 3_600_000L
    /** In December 2026: Monday is the 14th last week and the 21st this week. */
    private fun at(d: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, d, h, m).atZone(zone).toInstant().toEpochMilli()
    private val sunday = LocalDate.of(2026, 12, 27)
    private val now = at(27, 11)

    /** Home all the time but for [other], and with nothing at all in [missing]. */
    private fun life(from: Long, to: Long, other: List<TimeEntry> = emptyList(), missing: List<Span> = emptyList()) =
        (other + Spans.subtract(Span(from, to), other.map { Span(it.startMs, it.endMs) }).map { TimeEntry(it.startMs, it.endMs, 1, 1) })
            .flatMap { e -> Spans.subtract(Span(e.startMs, e.endMs), missing).map { e.copy(startMs = it.startMs, endMs = it.endMs) } }

    private fun work(d: Int, from: Int = 9, to: Int = 17) = TimeEntry(at(d, from), at(d, to), 2, 2)
    private fun night(d: Int, from: Int = 23, to: Int = 7) = Asleep(at(d - 1, from), at(d, to), at(d, to))

    private fun changes(entries: List<TimeEntry>, asleep: List<Asleep> = emptyList()): Map<Long, Long?> {
        val t = if (asleep.isEmpty()) tree else Sleep.tree(tree)
        return Rollups(t, days, asleep = asleep).totals(Sleep.split(entries, asleep, tree), sunday, Period.WEEK, upToMs = now).associate { it.category.id to it.deltaMs }
    }

    @Test fun `hours missing last week aren't a change`() {
        val e = life(at(14, 0), now, listOf(work(15), work(22)), listOf(Span(at(18, 20), at(19, 8))))
        assertTrue(changes(e).values.all { it == 0L })
        val m = Rollups(tree, days).matched(e, sunday, Period.WEEK, now)
        assertEquals(12 * hour, m.unrecordedMs); assertEquals((6 * 24 + 11 - 12) * hour, m.ms)
    }

    @Test fun `a real change still shows, and what went up came from somewhere`() {
        val c = changes(life(at(14, 0), now, listOf(work(15), work(22, to = 14)), listOf(Span(at(18, 20), at(19, 8)), Span(at(24, 1), at(24, 2)))))
        assertEquals(-3 * hour, c[2]); assertEquals(3 * hour, c[1]); assertEquals(0L, c.values.sumOf { it!! })
    }

    @Test fun `nights with no sleep recorded are neither less sleep nor more time at home`() {
        val lastWeek = (15..20).map { night(it) }; val thisWeek = listOf(night(22), night(23), night(24, to = 6))
        val e = life(at(14, 0), now)
        val c = changes(e, lastWeek + thisWeek)
        assertEquals(-hour, c[Sleep.ID]); assertEquals(hour, c[1])
        val r = Rollups(Sleep.tree(tree), days, asleep = lastWeek + thisWeek)
        val m = r.matched(Sleep.split(e, lastWeek + thisWeek, tree), sunday, Period.WEEK, now)
        assertEquals(3, m.nights); assertEquals(0L, m.unrecordedMs)
        val names = PeriodNames(Period.WEEK, r.rangeContaining(sunday, Period.WEEK), r.rangeContaining(sunday, Period.WEEK))
        assertEquals("Compared with the same point last week. Changes leave out 3 nights with sleep recorded in only one.", m.words(names) { "" })
    }

    @Test fun `an evening out still counts on a night with no sleep recorded`() {
        val out = TimeEntry(at(24, 20), at(25, 1), 3, 3)
        val c = changes(life(at(14, 0), now, listOf(out)), listOf(night(18)))
        assertEquals(5 * hour, c[3]); assertEquals(-2 * hour, c[Sleep.ID]); assertEquals(-3 * hour, c[1])
    }

    @Test fun `the last evening's sleep is left out too`() {
        val late = at(27, 23) + hour / 2
        val asleep = listOf(night(21))
        val c = Rollups(Sleep.tree(tree), days, asleep = asleep).totals(Sleep.split(life(at(14, 0), late), asleep, tree), sunday, Period.WEEK, upToMs = late)
        assertTrue(c.all { it.deltaMs == 0L })
    }

    @Test fun `nothing recorded before means no change to show`() {
        assertTrue(changes(life(at(21, 0), now)).values.all { it == null })
        val m = Rollups(tree, days).matched(life(at(21, 0), now), sunday, Period.WEEK, now)
        assertNull(m.changeM(listOf(TripInfo(at(22, 8), at(22, 9), 1000.0, TravelMode.WALKING))))
    }

    @Test fun `travel is compared over the same hours`() {
        fun trip(d: Int, km: Double) = TripInfo(at(d, 8), at(d, 9), km * 1000, TravelMode.DRIVING)
        // Friday's drive has nothing to be compared with, as last Friday wasn't recorded.
        val m = Rollups(tree, days).matched(life(at(14, 0), now, missing = listOf(Span(at(18, 0), at(19, 0)))), sunday, Period.WEEK, now)
        assertEquals(2000.0, m.changeM(listOf(trip(15, 10.0), trip(22, 12.0), trip(25, 300.0)))!!, 1e-6)
    }

    @Test fun `when the clocks change, each day is still set against its own`() {
        fun t(d: LocalDate, h: Int) = d.atTime(h, 0).atZone(zone).toInstant().toEpochMilli()
        // Clocks went forward on Sunday 27 September 2026, so last week was an hour short.
        val sat = LocalDate.of(2026, 10, 3); val from = LocalDate.of(2026, 9, 21)
        val w = listOf(TimeEntry(t(LocalDate.of(2026, 9, 27), 9), t(LocalDate.of(2026, 9, 27), 17), 2, 2), TimeEntry(t(LocalDate.of(2026, 10, 4), 9), t(LocalDate.of(2026, 10, 4), 17), 2, 2))
        val r = Rollups(tree, days)
        val c = r.totals(life(t(from, 0), t(sat.plusDays(2), 0), w), sat, Period.WEEK, upToMs = t(sat.plusDays(2), 0))
        assertTrue(c.all { it.deltaMs == 0L }, c.toString())
    }
}
