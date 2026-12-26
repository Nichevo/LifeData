package app.lifedata.core

import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SleepTest {
    private val days = LocalDays(ZoneOffset.UTC)
    private val d = LocalDate.of(2026, 12, 22)
    private fun t(h: Int, m: Int = 0) = days.startOf(d) + (h * 60 + m) * 60_000L
    private val tree = CategoryTree(CategoryTree.DEFAULTS + CategoryNode(20, "Bach", 1, 0))
    private fun home(a: Long, b: Long) = TimeEntry(a, b, 1, 5)
    private val night = listOf(Asleep(t(-2), t(1), t(6)), Asleep(t(1, 30), t(6), t(6)))

    @Test fun `sleep at home is counted apart, and nothing is lost`() {
        val split = Sleep.split(listOf(home(t(-5), t(8))), night, tree)
        assertEquals(listOf(1L, Sleep.ID, 1L, Sleep.ID, 1L), split.map { it.categoryId })
        assertEquals(13 * 3_600_000L, split.sumOf { it.endMs - it.startMs })
        assertEquals(split.map { it.endMs }.dropLast(1), split.map { it.startMs }.drop(1))
    }

    @Test fun `sleep elsewhere and on the way stays where it was`() {
        val away = listOf(TimeEntry(t(-5), t(8), 7, 9), TimeEntry(t(8), t(9), 6, null))
        assertEquals(away, Sleep.split(away, night + Asleep(t(8), t(9), t(9)), tree))
        assertEquals(Sleep.ID, Sleep.split(listOf(TimeEntry(t(2), t(3), 20, 9)), night, tree).single().categoryId)
    }

    @Test fun `nights with no sleep recorded are left alone`() {
        val e = listOf(home(t(-48), t(-30)), home(t(10), t(20)))
        assertEquals(e, Sleep.split(e, night, tree))
        assertEquals(e, Sleep.split(e, emptyList(), tree))
    }

    @Test fun `asleep shows up in the totals beside Home`() {
        val r = Rollups(Sleep.tree(tree), days)
        val totals = r.totals(Sleep.split(listOf(home(t(-5), t(8))), night, tree), d, Period.DAY).associate { it.category.id to it.ms }
        assertEquals(5 * 3_600_000L + 30 * 60_000L, totals[Sleep.ID])
        assertEquals(2 * 3_600_000L + 30 * 60_000L, totals[1L])
    }

    @Test fun `a night belongs to the day you woke up on`() {
        val byDay = Sleep.byDay(night, days)
        assertEquals(mapOf(d to 7 * 3_600_000L + 30 * 60_000L), byDay)
        val week = PeriodRange(LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 28))
        assertEquals(6 * 3_600_000L + 30 * 60_000L, Sleep.average(byDay + (d.plusDays(1) to 5 * 3_600_000L + 30 * 60_000L), week))
        assertNull(Sleep.average(byDay, PeriodRange(d.minusDays(9), d)))
    }

    @Test fun `when you woke and went to sleep`() {
        val next = Asleep(t(22, 7), t(30), t(30)); val nap = Asleep(t(14), t(15), t(15))
        assertEquals(t(6) to t(22, 7), Sleep.edges(night + nap + next, days, d))
        assertEquals(t(6) to null, Sleep.edges(night, days, d))
    }

    @Test fun `parts that touch become one, and a night recorded twice is one night`() {
        val watch = Sleep.Session(Span(0, 50), listOf(Span(10, 30), Span(0, 10), Span(40, 50), Span(45, 45)))
        val phone = Sleep.Session(Span(5, 55), listOf(Span(5, 55)))
        val nap = Sleep.Session(Span(60, 70), listOf(Span(60, 70)))
        assertEquals(listOf(Asleep(0, 30, 50), Asleep(40, 50, 50), Asleep(60, 70, 70)), Sleep.nights(listOf(nap, watch)))
        assertEquals(listOf(Asleep(0, 55, 55), Asleep(60, 70, 70)), Sleep.nights(listOf(watch, phone, nap)))
    }
}
