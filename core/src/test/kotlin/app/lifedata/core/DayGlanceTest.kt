package app.lifedata.core

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DayGlanceTest {
    private val zone = ZoneId.of("Pacific/Auckland")
    private val tree = CategoryTree(CategoryTree.DEFAULTS)
    private val names = mapOf(1L to "Home", 2L to "Office", 3L to "Beach")
    private val mon = LocalDate.of(2026, 12, 14)
    private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private fun glance(e: List<TimeEntry>, trips: List<TripInfo> = emptyList()) =
        DayGlance(e, trips, names, tree, LocalDays(zone), at(mon.plusDays(5), 12))

    private val workday = listOf(
        TimeEntry(at(mon.minusDays(1), 18), at(mon, 8), 1, 1),
        TimeEntry(at(mon, 8), at(mon, 8, 30), CategoryTree.TRAVEL_ID, null),
        TimeEntry(at(mon, 8, 30), at(mon, 17), 2, 2),
        TimeEntry(at(mon, 17), at(mon, 17, 40), CategoryTree.TRAVEL_ID, null),
        TimeEntry(at(mon, 17, 40), at(mon.plusDays(1), 7), 1, 1),
    )

    @Test
    fun `a work day is work even though more hours were at home`() {
        val g = glance(workday)
        assertEquals(DaySquare(mon, 2, false), g.square(mon))
        // Next day only has the small hours recorded, so it falls back to the whole day.
        assertEquals(1L, g.square(mon.plusDays(1)).categoryId)
        assertEquals(DaySquare(mon.plusDays(3), null, false), g.square(mon.plusDays(3)))
    }

    @Test
    fun `away needs a recorded day with no time at home`() {
        val beach = TimeEntry(at(mon.plusDays(2), 0), at(mon.plusDays(3), 0), 3, 3)
        assertTrue(glance(workday + beach).square(mon.plusDays(2)).away)
        // Without any known home there is nothing to be away from.
        assertEquals(3L, glance(listOf(beach)).square(mon.plusDays(2)).categoryId)
    }

    @Test
    fun `subcategories count as their top level`() {
        val shop = TimeEntry(at(mon, 9), at(mon, 12), 8, 3)
        assertEquals(5L, glance(listOf(shop)).square(mon).categoryId)
    }

    @Test
    fun `headline for a work day`() {
        val trips = listOf(
            TripInfo(at(mon, 8), at(mon, 8, 30), 1600.0, TravelMode.WALKING),
            TripInfo(at(mon, 17), at(mon, 17, 40), 1500.0, TravelMode.WALKING),
        )
        assertEquals("8h 30m at work, 2 walks (3.1 km). Home by 5:40 pm.", glance(workday, trips).headline(mon))
    }

    @Test
    fun `headline for other days`() {
        val home = TimeEntry(at(mon, 0), at(mon.plusDays(1), 0), 1, 1)
        assertEquals("At home all day.", glance(listOf(home)).headline(mon))
        val beach = TimeEntry(at(mon, 10), at(mon, 13), 3, 3)
        assertEquals("3h 00m at Beach.", glance(listOf(beach)).headline(mon))
        assertNull(glance(emptyList()).headline(mon))
    }

    @Test
    fun `peek counts only that day`() {
        val p = glance(workday, listOf(TripInfo(at(mon, 8), at(mon, 8, 30), 12_000.0, TravelMode.DRIVING))).peek(mon)
        assertEquals(12_000.0, p.distanceM)
        assertEquals(2, p.places)
        assertEquals(1, p.newPlaces) // the office; home was first seen the day before
        assertEquals((8 * 60 + 30 + 70) * 60_000L, p.awayMs)
        assertEquals(0f, p.slices.first().from)
        assertEquals(1f, p.slices.last().to)
    }

    @Test
    fun `overlapping sleep is counted once`() {
        assertEquals(10L, DayGlance.unionMs(listOf(0L to 8L, 2L to 5L, 6L to 10L)))
        assertEquals(6L, DayGlance.unionMs(listOf(10L to 13L, 0L to 3L)))
        assertEquals(0L, DayGlance.unionMs(emptyList()))
    }
}
