package app.lifedata.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SiteBreakdownTest {
    private val degPerM = 1.0 / 111_195.0
    private val lat0 = -36.85; private val lon0 = 174.76
    private fun at(northM: Double, eastM: Double) = lat0 + northM * degPerM to lon0 + eastM * degPerM / Math.cos(Math.toRadians(lat0))
    private fun box(n: Double, e: Double, size: Double) = listOf(at(n, e), at(n, e + size), at(n - size, e + size), at(n - size, e))
    private val desk = Zone("Desk", box(20.0, 0.0, 20.0)) // a 20 m square at the site's north-west
    private val start = 1_700_000_000_000L
    private val min = 60_000L

    private fun p(t: Long, n: Double, e: Double, acc: Float = 15f) = at(n, e).let { (la, lo) -> TrackPoint(start + t, la, lo, acc, null, null) }

    @Test fun deskWalkAndElsewhere() {
        val pts = buildList {
            // 9:00-11:00 at the desk: a few heartbeat fixes, one wild indoor fix that shouldn't count.
            add(p(0, 10.0, 10.0)); add(p(30 * min, 12.0, 8.0)); add(p(60 * min, 150.0, 150.0, 90f)); add(p(90 * min, 9.0, 11.0))
            // 11:00-11:05 walk 300 m east to another building, a fix every 15 s.
            for (i in 0..20) add(p(120 * min + i * 15_000L, 10.0, 10.0 + i * 14.6))
            // 11:10-12:00 in a meeting over there.
            add(p(150 * min, 12.0, 305.0)); add(p(170 * min, 9.0, 300.0))
        }
        val r = SiteBreakdown.of(pts, start, start + 180 * min, listOf(desk))
        assertEquals(1, r.walks.size)
        assertEquals(292.0, r.walkM, 15.0)
        assertEquals((120 * min).toDouble(), r.zoneMs["Desk"]!!.toDouble(), 2.0 * min)
        assertTrue(r.elsewhereMs in 45 * min..62 * min, "elsewhere ${r.elsewhereMs / min} min")
    }

    @Test fun zonesRoundTrip() {
        val z = listOf(desk, Zone("Lab|1", box(0.0, 50.0, 10.0)))
        val back = SiteBreakdown.decode(SiteBreakdown.encode(z))
        assertEquals(listOf("Desk", "Lab 1"), back.map { it.name })
        assertEquals(4, back[0].area.size)
    }
}
