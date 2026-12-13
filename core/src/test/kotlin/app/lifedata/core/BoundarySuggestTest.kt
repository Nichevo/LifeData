package app.lifedata.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BoundarySuggestTest {
    private val degPerM = 1.0 / 111_195.0
    private val lat0 = -36.85; private val lon0 = 174.76
    private fun p(t: Long, n: Double, e: Double, acc: Float = 15f) =
        TrackPoint(t * 60_000L, lat0 + n * degPerM, lon0 + e * degPerM / Math.cos(Math.toRadians(lat0)), acc, null, null)

    @Test fun borderCoversSiteAndIgnoresStrays() {
        // Fixes spread over a 300 m x 200 m site, plus one wild fix 2 km away and one inaccurate one.
        val pts = (0 until 60).map { i -> p(i.toLong(), (i % 6) * 40.0, (i / 6) * 33.0) } + p(100, 2000.0, 0.0) + p(101, 900.0, 900.0, 300f)
        val b = assertNotNull(BoundarySuggest.border(pts))
        assertTrue(Area.contains(b, lat0 + 100 * degPerM, lon0 + 150 * degPerM / Math.cos(Math.toRadians(lat0))))
        assertFalse(Area.contains(b, lat0 + 2000 * degPerM, lon0))
        assertTrue(Area.sizeM2(b) in 50_000.0..120_000.0, "size ${Area.sizeM2(b)}")
    }

    @Test fun zoneFindsWhereYouSitLongest() {
        // Hours of fixes around a desk at (100, 100); short stints elsewhere.
        val desk = (0 until 40).map { i -> p(i * 10L, 100.0 + (i % 3) * 4, 100.0 - (i % 4) * 3) }
        val other = (0 until 6).map { i -> p(400 + i * 10L, 10.0, 250.0) }
        val (zone, share) = assertNotNull(BoundarySuggest.zone(desk + other))
        assertTrue(Area.contains(zone, lat0 + 102 * degPerM, lon0 + 97 * degPerM / Math.cos(Math.toRadians(lat0))))
        assertTrue(share > 0.8, "share $share")
        assertEquals(35.0 * 35.0, Area.sizeM2(zone), 60.0)
    }
}
