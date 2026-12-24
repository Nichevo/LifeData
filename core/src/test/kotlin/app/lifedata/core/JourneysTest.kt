package app.lifedata.core

import app.lifedata.core.TravelMode.DRIVING
import app.lifedata.core.TravelMode.FLYING
import app.lifedata.core.TravelMode.TRAIN
import app.lifedata.core.TravelMode.WALKING
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JourneysTest {
    private val min = 60_000L
    private fun t(h: Int, m: Int = 0) = LocalDate.of(2026, 12, 23).atTime(h, m).toInstant(ZoneOffset.UTC).toEpochMilli()

    // ---- Legs within one recorded trip ------------------------------------------------------------

    /** Fixes every 15 s along a line, at each speed (m/s) for so many minutes. */
    private fun line(vararg parts: Pair<Double, Int>): List<GeoPoint> {
        val out = mutableListOf(GeoPoint(t(8), 0.0, 20.0))
        for ((speed, mins) in parts) repeat(mins * 4) { out += out.last().let { it.copy(timeMs = it.timeMs + 15_000, lat = it.lat + speed * 15 / 111_195) } }
        return out
    }
    private fun split(points: List<GeoPoint>, vararg events: Pair<Long, TravelMode?>) = Legs.split(Span(points.first().timeMs, points.last().timeMs), points, events.toList())

    @Test fun `walk, drive, walk is cut where the speed changed, not where the phone noticed`() {
        val p = line(1.3 to 4, 12.0 to 17, 1.3 to 10)
        val legs = split(p, t(7, 59) to WALKING, t(8, 5, 30) to DRIVING, t(8, 22, 40) to WALKING)
        assertEquals(listOf(Span(t(8), t(8, 4)), Span(t(8, 4), t(8, 21)), Span(t(8, 21), t(8, 31))), legs)
    }

    @Test fun `without an activity change it stays one trip`() {
        val p = line(1.3 to 4, 12.0 to 17, 1.3 to 10)
        val whole = listOf(Span(p.first().timeMs, p.last().timeMs))
        assertEquals(whole, split(p))
        assertEquals(whole, split(p, t(7, 59) to DRIVING, t(8, 10) to null))
    }

    @Test fun `a walk of a minute, or one at driving speed, isn't a leg`() {
        assertEquals(1, split(line(1.3 to 1, 12.0 to 17), t(7, 59) to WALKING, t(8, 1) to DRIVING).size)
        assertEquals(1, split(line(12.0 to 30), t(7, 59) to DRIVING, t(8, 10) to WALKING, t(8, 20) to DRIVING).size)
    }

    @Test fun `standing still on the way belongs to what you were doing`() {
        val p = line(1.3 to 6, 0.0 to 3, 20.0 to 15)
        assertEquals(listOf(Span(t(8), t(8, 9)), Span(t(8, 9), t(8, 24))), split(p, t(7, 59) to WALKING, t(8, 6) to null, t(8, 10) to DRIVING))
    }

    @Test fun `cutting a leg again changes nothing`() {
        val p = line(1.3 to 6, 14.0 to 20, 1.2 to 5)
        val events = arrayOf(t(8) to WALKING, t(8, 8) to DRIVING, t(8, 28) to WALKING)
        val legs = split(p, *events)
        assertEquals(3, legs.size)
        for (l in legs) assertEquals(listOf(l), Legs.split(l, p.filter { it.timeMs in l.startMs..l.endMs }, events.toList()))
    }

    // ---- Journeys -----------------------------------------------------------------------------------

    private val home = JourneyStay(1, Span(t(0), t(7, 42)), 1, couldBeWait = false)
    private val station = JourneyStay(2, Span(t(7, 51), t(7, 57)), 2, couldBeWait = true)
    private val work = JourneyStay(3, Span(t(8, 26), t(12)), 3, couldBeWait = false)
    private val walk = JourneyLeg(Span(t(7, 42), t(7, 51)), WALKING, 720.0, 1)
    private val train = JourneyLeg(Span(t(7, 57), t(8, 19)), TRAIN, 13_300.0, 2)
    private val walk2 = JourneyLeg(Span(t(8, 19), t(8, 26)), WALKING, 560.0, 3)

    @Test fun `walk, wait, train, walk is one journey from door to door`() {
        val j = Journeys.of(listOf(home, station, work), listOf(walk, train, walk2)).single()
        assertEquals(1L to 3L, j.fromId to j.toId)
        assertEquals(listOf(WALKING, TRAIN, WALKING), j.legs.map { it.mode })
        assertEquals(listOf(JourneyWait(station.span, 2, 2)), j.waits)
        assertEquals(listOf(44 * min, 38 * min, 6 * min), listOf(j.span.ms, j.movingMs, j.waitingMs))
        assertEquals(TRAIN, j.mode)
        assertEquals(14_580.0, j.distanceM, 0.1)
    }

    private fun count(stop: JourneyStay, second: TravelMode = TRAIN, marks: List<JourneyMark> = emptyList()): Int {
        val on = Span(stop.span.endMs, stop.span.endMs + 20 * min)
        return Journeys.of(listOf(home, stop, work.copy(span = Span(on.endMs, on.endMs + 60 * min))), listOf(walk, JourneyLeg(on, second, 9_000.0)), marks).size
    }

    @Test fun `somewhere you went for its own sake ends the journey`() {
        assertEquals(1, count(station))
        assertEquals(2, count(station, second = WALKING), "still walking afterwards, so it was a stop")
        assertEquals(2, count(station.copy(couldBeWait = false)), "filed as a shop, say")
        assertEquals(2, count(station.copy(yours = true)), "you wrote about it")
        val long = station.copy(span = Span(t(7, 51), t(8, 31)))
        assertEquals(2, count(long), "40 minutes at a place that isn't known to be a station")
        assertEquals(1, count(long.copy(hub = true)))
        val airport = station.copy(span = Span(t(7, 51), t(10, 40)), hub = true)
        assertEquals(2, count(airport)); assertEquals(1, count(airport, second = FLYING))
    }

    @Test fun `what you say about a stop wins, even once it has moved a little`() {
        val said = Span(station.span.startMs + min, station.span.endMs + min)
        assertEquals(2, count(station, marks = listOf(JourneyMark(said, together = false))))
        assertEquals(1, count(station.copy(couldBeWait = false), marks = listOf(JourneyMark(said, together = true))))
        assertEquals(1, count(station, second = WALKING, marks = listOf(JourneyMark(said, together = true))))
        assertEquals(1, count(station, marks = listOf(JourneyMark(Span(t(8, 19), t(8, 19)), together = false))), "that was about another change")
    }

    @Test fun `two drives in a row, a stop inside a drive and unrecorded time aren't joined`() {
        fun leg(from: Long, to: Long, m: TravelMode) = JourneyLeg(Span(from, to), m, 5_000.0)
        assertEquals(2, Journeys.of(emptyList(), listOf(leg(t(9), t(9, 20), DRIVING), leg(t(9, 23), t(9, 40), DRIVING))).size)
        assertEquals(1, Journeys.of(emptyList(), listOf(leg(t(9), t(9, 20), DRIVING), leg(t(9, 20), t(9, 40), DRIVING))).size, "one drive in two pieces")
        assertEquals(2, Journeys.of(emptyList(), listOf(leg(t(9), t(9, 20), WALKING), leg(t(10), t(10, 40), DRIVING))).size)
        val shop = JourneyStay(9, Span(t(9, 5), t(9, 12)), 9, couldBeWait = true)
        assertEquals(2, Journeys.of(listOf(shop), listOf(leg(t(9), t(9, 20), DRIVING), leg(t(9, 20), t(9, 40), WALKING))).size)
        val short = Journeys.of(emptyList(), listOf(leg(t(9), t(9, 20), WALKING), leg(t(9, 24), t(9, 40), DRIVING))).single()
        assertEquals(listOf(JourneyWait(Span(t(9, 20), t(9, 24)))), short.waits)
        assertNull(short.fromId)
        assertTrue(short.hasLegs)
    }

    @Test fun `a trip on its own is a journey with one leg`() {
        val j = Journeys.of(listOf(home, work), listOf(JourneyLeg(Span(t(7, 42), t(8, 20)), DRIVING, 9_000.0))).single()
        assertFalse(j.hasLegs)
        assertEquals(1L to 3L, j.fromId to j.toId)
    }

    @Test fun `each way of making a route is compared door to door`() {
        val day = 86_400_000L
        val stays = ArrayList<JourneyStay>(); val legs = ArrayList<JourneyLeg>()
        fun Span.on(d: Int) = Span(startMs + d * day, endMs + d * day)
        repeat(6) { d ->
            stays += home.copy(span = home.span.on(d)); stays += work.copy(span = work.span.on(d))
            if (d < 4) { stays += station.copy(span = station.span.on(d)); listOf(walk, train, walk2).forEach { legs += it.copy(span = it.span.on(d)) } }
            else legs += JourneyLeg(Span(t(7, 50), t(8, 26)).on(d), DRIVING, 15_000.0)
        }
        val r = Routes.of(Journeys.of(stays, legs), 0, LocalDays(ZoneOffset.UTC)).single()
        assertEquals(listOf(TRAIN to 4, DRIVING to 2), r.ways.map { it.mode to it.runs })
        assertEquals(listOf(44 * min, 36 * min), r.ways.map { it.typical.span.ms })
        assertEquals(6, r.runs.size)
    }

    private fun t(h: Int, m: Int, s: Int) = t(h, m) + s * 1000L
}
