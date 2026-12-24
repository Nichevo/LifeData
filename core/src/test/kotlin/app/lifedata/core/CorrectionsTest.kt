package app.lifedata.core

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CorrectionsTest {
    private val min = 60_000L
    private val hour = 60 * min
    private fun span(fromMin: Int, toMin: Int) = Span(fromMin * min, toMin * min)
    private fun held(id: Long, s: Span, startOpen: Boolean = false, endOpen: Boolean = false) = Held(id, s, startOpen, endOpen)

    @Test fun `cutting a visit out of a longer one keeps both sides`() {
        assertEquals(listOf(span(0, 180), span(210, 480)), Spans.subtract(span(0, 480), listOf(span(180, 210))))
    }

    @Test fun `slivers are dropped but an untouched short span is kept`() {
        assertEquals(listOf(span(31, 60)), Spans.subtract(span(0, 60), listOf(span(1, 31))))
        assertEquals(listOf(span(0, 1)), Spans.subtract(span(0, 1), listOf(span(5, 9))))
        assertEquals(emptyList(), Spans.subtract(span(10, 20), listOf(span(0, 12), span(11, 30))))
    }

    @Test fun `overlapping spans join up`() {
        assertEquals(listOf(span(0, 30), span(40, 50)), Spans.union(listOf(span(40, 50), span(10, 30), span(0, 10))))
    }

    @Test fun `covered time grows and says what is still free`() {
        val c = Covered(listOf(span(0, 60), span(120, 180)))
        assertEquals(listOf(span(60, 120), span(180, 240)), c.free(span(30, 240)))
        assertEquals(90 * min, c.coveredMs(span(30, 240)))
        c.add(span(50, 130))
        assertEquals(emptyList(), c.free(span(10, 170)))
        assertEquals(listOf(span(180, 200)), c.free(span(100, 200)))
    }

    @Test fun `an open end follows the stay it belongs to`() {
        val h = Corrections.follow(listOf(held(1, span(0, 60), startOpen = true, endOpen = true)), listOf(span(0, 300)))
        assertEquals(span(0, 300), h.single().span)
    }

    @Test fun `a fixed end stays where you put it`() {
        assertEquals(span(0, 60), Corrections.follow(listOf(held(1, span(0, 60), startOpen = true)), listOf(span(0, 300))).single().span)
    }

    @Test fun `an open end stops at the next thing you set`() {
        val h = Corrections.follow(listOf(held(1, span(0, 60), endOpen = true), held(2, span(100, 120))), listOf(span(0, 300)))
        assertEquals(span(0, 100), h.first().span)
    }

    @Test fun `a corrected visit doesn't run on into the next stay`() {
        // It was saved as ending a minute after the next stay is now seen to begin.
        val h = Corrections.follow(listOf(held(1, span(0, 62), startOpen = true, endOpen = true)), listOf(span(0, 60), span(61, 300)))
        assertEquals(span(0, 60), h.single().span)
    }

    @Test fun `a visit swallowed by a longer stay doesn't take it over`() {
        val h = Corrections.follow(listOf(held(-1, span(100, 110), startOpen = true, endOpen = true)), listOf(span(0, 600)))
        assertEquals(span(100, 110), h.single().span)
    }

    @Test fun `the second half of a split keeps counting`() {
        val halves = listOf(held(1, span(0, 60), startOpen = true), held(2, span(60, 90), endOpen = true))
        assertEquals(listOf(span(0, 60), span(60, 400)), Corrections.follow(halves, listOf(span(0, 400))).map { it.span })
    }

    // ---- Edit times ---------------------------------------------------------------------------

    private val nz = ZoneId.of("Pacific/Auckland")
    private val monday = LocalDate.of(2026, 12, 14)
    private fun at(d: LocalDate, h: Int, m: Int, s: Int = 0) = d.atTime(h, m, s).atZone(nz).toInstant().toEpochMilli()
    private val evening = at(monday, 17, 17, 42)
    private val morning = at(monday.plusDays(1), 7, 0, 5)

    @Test fun `saving an overnight visit unchanged changes nothing`() {
        assertEquals(Span(evening, morning), VisitTimes.edited(evening, morning, LocalTime.of(17, 17), LocalTime.of(7, 0), nz))
    }

    @Test fun `changing one end of an overnight visit keeps it on the same night`() {
        assertEquals(Span(evening, at(monday.plusDays(1), 7, 30)), VisitTimes.edited(evening, morning, LocalTime.of(17, 17), LocalTime.of(7, 30), nz))
        assertEquals(Span(at(monday, 18, 0), morning), VisitTimes.edited(evening, morning, LocalTime.of(18, 0), LocalTime.of(7, 0), nz))
        assertEquals(Span(evening, at(monday, 22, 0)), VisitTimes.edited(evening, morning, LocalTime.of(17, 17), LocalTime.of(22, 0), nz))
    }

    @Test fun `a start near midnight moves to the nearest side of it`() {
        val s = at(monday, 0, 10); val e = at(monday, 9, 0)
        assertEquals(at(monday.minusDays(1), 23, 50), VisitTimes.edited(s, e, LocalTime.of(23, 50), LocalTime.of(9, 0), nz).startMs)
    }

    @Test fun `a stay of several days keeps its days`() {
        val e = at(monday.plusDays(3), 9, 0)
        assertEquals(at(monday.plusDays(3), 10, 0), VisitTimes.edited(evening, e, LocalTime.of(17, 17), LocalTime.of(10, 0), nz).endMs)
    }

    @Test fun `an added visit can run past midnight`() {
        assertEquals(Span(at(monday, 22, 0), at(monday.plusDays(1), 1, 0)), VisitTimes.added(monday, LocalTime.of(22, 0), LocalTime.of(1, 0), nz))
    }

    @Test fun `a split time after midnight is found from the evening before`() {
        assertEquals(at(monday.plusDays(1), 2, 0), VisitTimes.firstAfter(evening, LocalTime.of(2, 0), nz))
        assertEquals(at(monday, 23, 0), VisitTimes.firstAfter(evening, LocalTime.of(23, 0), nz))
    }

    // ---- Trips --------------------------------------------------------------------------------

    @Test fun `the activity that took longest names the trip`() {
        val drive = listOf(0L to TravelMode.DRIVING, 15 * min to TravelMode.WALKING)
        assertEquals(TravelMode.DRIVING, TravelModes.mainActivity(drive, min, 17 * min))
        assertEquals(TravelMode.WALKING, TravelModes.mainActivity(listOf(0L to TravelMode.DRIVING, 2 * min to null, 3 * min to TravelMode.WALKING), 0, 20 * min))
        assertEquals(null, TravelModes.mainActivity(listOf(0L to null), 0, 20 * min))
    }

    @Test fun `a fast walk with a car's top speed is a drive`() {
        assertEquals(TravelMode.DRIVING, TravelModes.decide(TravelMode.WALKING, 4_600.0, 17 * min, listOf(GeoPoint(0, 0.0, 0.0, 5f, 14f))))
        assertEquals(TravelMode.RUNNING, TravelModes.decide(TravelMode.WALKING, 5_000.0, 30 * min, listOf(GeoPoint(0, 0.0, 0.0, 5f, 4f))))
    }

    @Test fun `heights come from one source, never a mix`() {
        val gps = List<Double?>(100) { 80.0 }
        val half = List(100) { if (it < 50) 50.0 else null }
        assertEquals(gps, TripStats.heights(half, gps).values)
        assertFalse(TripStats.heights(half, gps).fromTerrain)
        val sampled = List(100) { if (it % 5 == 0) 50.0 else null }
        assertTrue(TripStats.heights(sampled, gps).fromTerrain)
        assertTrue(TripStats.heights(half, List(100) { null }).fromTerrain)
    }

    @Test fun `leaving a border needs more than a wobble over the edge`() {
        val r = 0.002
        val box = listOf(-r to -r, -r to r, r to r, r to -r)
        fun p(lat: Double, acc: Float = 10f) = GeoPoint(0, lat, 0.0, acc, null)
        assertFalse(Area.leaves(box, listOf(p(0.0), p(r + 0.0003), p(r + 0.0003))))
        assertFalse(Area.leaves(box, listOf(p(0.0), p(r + 0.01), p(0.0))))
        assertFalse(Area.leaves(box, listOf(p(r + 0.001, 100f), p(r + 0.001, 100f))))
        assertTrue(Area.leaves(box, listOf(p(r + 0.003), p(r + 0.006))))
    }

    @Test fun `drill totals count every minute once`() {
        val tree = CategoryTree(CategoryTree.DEFAULTS)
        val r = Rollups(tree, LocalDays(nz))
        fun e(from: Int, to: Int, cat: Long, place: Long?) = TimeEntry(at(monday, from, 0), at(monday, to, 0), cat, place)
        // One shop, once filed under Shopping itself and once under its Supermarkets group.
        val entries = listOf(e(10, 11, 8, 50), e(14, 15, 5, 50), e(8, 9, CategoryTree.TRAVEL_ID, null))
        val shopping = r.drill(entries, monday, Period.DAY, 5, at(monday, 20, 0))
        assertEquals(2 * hour, shopping.totalMs)
        assertEquals(listOf(DrillPlace(50, hour, 1)), shopping.places)
        val travel = r.drill(entries, monday, Period.DAY, CategoryTree.TRAVEL_ID, at(monday, 20, 0))
        assertEquals(hour, travel.travelMs)
        assertEquals(hour, travel.totalMs)
        // Time still to come isn't counted.
        assertEquals(hour / 2, r.drill(entries, monday, Period.DAY, CategoryTree.TRAVEL_ID, at(monday, 8, 30)).totalMs)
    }

    @Test fun `a car trip you deleted isn't fetched again`() {
        val m = MileageLog.parseManifest("""{"schema_version":1,"trips":[
            {"id":"a","revision":"1","path":"trips/2026/a.json"},{"id":"b","revision":"1","path":"trips/2026/b.json"}]}""")
        assertEquals(listOf("b"), MileageLog.plan(m, emptyMap(), skip = setOf("a")).fetch.map { it.id })
    }
}
