package app.lifedata.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InsightsTest {
    private val zone = ZoneId.of("Pacific/Auckland")
    private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private val mon = LocalDate.of(2026, 12, 7)
    private val tree = CategoryTree(CategoryTree.DEFAULTS)

    @Test
    fun `place stats`() {
        val v = listOf(at(mon, 9) to at(mon, 10), at(mon.plusDays(2), 9) to at(mon.plusDays(2), 12), at(mon.plusDays(7), 17) to at(mon.plusDays(7), 18))
        val s = PlaceStatsCalc.of(v, LocalDays(zone))!!
        assertEquals(5 * 3_600_000L, s.totalMs)
        assertEquals(3, s.visits)
        assertEquals(3 * 3_600_000L, s.longestMs)
        assertEquals(DayOfWeek.WEDNESDAY, s.busiestDay)
        assertEquals(9, s.usualArrivalHour)
    }

    @Test
    fun `goals count time, visits and distance`() {
        val week = at(mon, 0) to at(mon.plusDays(7), 0)
        val gym = 4L
        val entries = listOf(
            TimeEntry(at(mon, 18), at(mon, 19), gym, 10),
            TimeEntry(at(mon.plusDays(3), 18), at(mon.plusDays(3), 19, 30), gym, 10),
            TimeEntry(at(mon.minusDays(1), 18), at(mon.minusDays(1), 19), gym, 10), // last week
        )
        val trips = listOf(TripInfo(at(mon, 7), at(mon, 8), 5_000.0, TravelMode.WALKING), TripInfo(at(mon, 9), at(mon, 10), 20_000.0, TravelMode.DRIVING))
        assertEquals(2.5, Goals.progress(Goal(1, GoalKind.TIME, 3.0, gym), entries, trips, tree, week).value, 1e-9)
        val visits = Goals.progress(Goal(2, GoalKind.VISITS, 2.0, gym), entries, trips, tree, week)
        assertEquals(2.0, visits.value); assertTrue(visits.met)
        assertEquals(5.0, Goals.progress(Goal(3, GoalKind.DISTANCE, 10.0, mode = TravelMode.WALKING), entries, trips, tree, week).value, 1e-9)
        val limit = Goals.progress(Goal(4, GoalKind.DISTANCE, 10.0, mode = TravelMode.DRIVING, atMost = true), entries, trips, tree, week)
        assertTrue(!limit.met)
    }

    @Test
    fun `travel by mode compares with previous period`() {
        val cur = at(mon, 0) to at(mon.plusDays(7), 0)
        val prev = at(mon.minusDays(7), 0) to at(mon, 0)
        val trips = listOf(
            TripInfo(at(mon, 7), at(mon, 8), 4_000.0, TravelMode.WALKING),
            TripInfo(at(mon.minusDays(3), 7), at(mon.minusDays(3), 8), 6_000.0, TravelMode.WALKING),
        )
        val walk = TravelStats.byMode(trips, cur, prev, Matched(listOf(Span(cur.first, cur.second)), listOf(Span(prev.first, prev.second)), 0, 0)).single()
        assertEquals(4_000.0, walk.distanceM, 1e-6)
        assertEquals(6_000.0, walk.previousDistanceM, 1e-6)
        assertEquals(1, walk.trips)
        assertEquals(-2_000.0, walk.deltaM!!, 1e-6)
    }
}
