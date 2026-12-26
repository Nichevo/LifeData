package app.lifedata.core

import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CompareTest {
    private val days = LocalDays(ZoneOffset.UTC)
    private val tree = CategoryTree(CategoryTree.DEFAULTS)
    private fun at(d: LocalDate, h: Int) = days.startOf(d) + h * 3_600_000L
    private val dec = LocalDate.of(2026, 12, 1)
    private fun full(d: LocalDate, work: Int, place: Long = 2) = listOf(TimeEntry(at(d, 0), at(d, 24 - work), 1, 1), TimeEntry(at(d, 24 - work), at(d, 24), 2, place))
    private fun range(a: LocalDate, n: Long) = PeriodRange(a, a.plusDays(n))

    @Test fun `days with nothing recorded don't drag the average down`() {
        val c = Compare(full(dec, 8) + full(dec.plusDays(3), 4), emptyList(), tree, days, at(dec.plusDays(20), 0))
        val a = c.average(range(dec, 10))!!
        assertEquals(2.0, a.days)
        assertEquals(6 * 3_600_000L, a.ms[2])
        assertNull(c.average(range(dec.minusDays(30), 10)))
    }

    @Test fun `today counts for the part of it gone by`() {
        val c = Compare(full(dec, 0) + TimeEntry(at(dec.plusDays(1), 0), at(dec.plusDays(1), 12), 1, 1), emptyList(), tree, days, at(dec.plusDays(1), 12))
        val a = c.average(range(dec, 26))!!
        assertEquals(1.5, a.days)
        assertEquals(24 * 3_600_000L, a.ms[1])
    }

    @Test fun `one long stay covers every day of it`() =
        assertEquals(10.0, Compare(listOf(TimeEntry(at(dec, 0), at(dec, 240), 1, 1)), emptyList(), tree, days, at(dec, 900)).average(range(dec, 31))!!.days)

    @Test fun `distances and places`() {
        val trips = listOf(TripInfo(at(dec, 8), at(dec, 9), 4000.0, TravelMode.WALKING), TripInfo(at(dec, 23), at(dec, 25), 10_000.0, TravelMode.DRIVING))
        val c = Compare(full(dec.minusDays(1), 8) + full(dec, 8, place = 3), trips, tree, days, at(dec, 48))
        val a = c.average(range(dec, 1))!!
        assertEquals(4000.0, a.walkedM); assertEquals(5000.0, a.drivenM)
        assertEquals(2, a.places); assertEquals(1, a.newPlaces)
        val rows = c.categories(a, c.average(range(dec.minusDays(1), 1))!!)
        assertEquals(listOf("Home", "Work"), rows.map { it.category.name })
    }

    @Test fun `picking the stretches`() {
        assertEquals(PeriodRange(LocalDate.of(2025, 12, 1), LocalDate.of(2025, 12, 27)), Compare.yearBefore(range(dec, 26)))
        val (after, before) = Compare.around(dec, LocalDate.of(2026, 12, 26))
        assertEquals(range(dec, 26), after); assertEquals(PeriodRange(LocalDate.of(2026, 11, 5), dec), before)
        assertEquals(56, Compare.length(Compare.around(dec.minusYears(1), dec).first))
    }
}
