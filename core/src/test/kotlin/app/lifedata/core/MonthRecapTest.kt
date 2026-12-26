package app.lifedata.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MonthRecapTest {
    private val days = LocalDays(ZoneOffset.UTC)
    private val rollups = Rollups(CategoryTree(CategoryTree.DEFAULTS), days)
    private fun at(m: Int, d: Int, h: Int) = days.startOf(LocalDate.of(2026, m, d)) + h * 3_600_000L
    private val nov = YearMonth.of(2026, 11)
    private val now = at(12, 26, 0)
    private val entries = listOf(
        TimeEntry(at(10, 5, 0), at(10, 6, 0), 1, 1), TimeEntry(at(10, 7, 9), at(10, 7, 11), 3, 2),
        TimeEntry(at(10, 31, 12), at(11, 2, 12), 1, 1), TimeEntry(at(11, 3, 9), at(11, 3, 19), 3, 2),
        TimeEntry(at(11, 4, 9), at(11, 4, 10), 5, 3), TimeEntry(at(11, 5, 9), at(11, 5, 12), 5, 4),
    )

    @Test fun `the month's places, new ones and changes`() {
        // At home whenever it wasn't one of those, so that there's something to compare each hour with.
        val whole = Span(at(10, 1, 0), now)
        val r = MonthRecap.of(nov, entries + Spans.subtract(whole, entries.map { Span(it.startMs, it.endMs) }).map { TimeEntry(it.startMs, it.endMs, 1, 1) }, emptyList(), rollups, now)!!
        assertEquals(4, r.places); assertEquals(listOf(4L, 3L), r.newPlaces)
        assertEquals(1L, r.top.first().placeId)
        assertEquals(listOf("Social" to 8, "Shopping" to 4), r.changes.map { it.category.name to (it.deltaMs!! / 3_600_000).toInt() }.filter { it.second > 0 })
    }

    @Test fun `travel, and the longest trip`() {
        val trips = listOf(TripInfo(at(11, 1, 9), at(11, 1, 10), 5000.0, TravelMode.WALKING), TripInfo(at(11, 14, 9), at(11, 14, 12), 212_000.0, TravelMode.DRIVING), TripInfo(at(12, 1, 9), at(12, 1, 12), 900_000.0, TravelMode.FLYING))
        val r = MonthRecap.of(nov, entries, trips, rollups, now)!!
        assertEquals(217_000.0, r.travelledM); assertEquals(5000.0, r.footM); assertEquals(trips[1], r.longest)
    }

    @Test fun `days are counted for a place you stayed at overnight`() {
        assertEquals(RecapPlace(1, 36 * 3_600_000L, 1, 2), MonthRecap.of(nov, entries, emptyList(), rollups, now)!!.top.first())
    }

    @Test fun `nothing to compare with before recording began`() {
        assertEquals(emptyList(), MonthRecap.of(YearMonth.of(2026, 10), entries, emptyList(), rollups, now)!!.changes)
        assertNull(MonthRecap.of(YearMonth.of(2026, 9), entries, emptyList(), rollups, now))
    }

    @Test fun `it comes once, on the morning of the 1st or soon after`() {
        fun due(d: Int, h: Int, sent: String?) = MonthRecap.due(LocalDateTime.of(2026, 12, d, h, 0), sent)
        assertNull(due(1, 8, null)); assertEquals(nov, due(1, 9, "2026-10")); assertEquals(nov, due(3, 2, null))
        assertNull(due(1, 12, "2026-11")); assertNull(due(6, 12, null))
    }
}
