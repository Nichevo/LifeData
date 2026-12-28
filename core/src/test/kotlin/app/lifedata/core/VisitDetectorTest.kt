package app.lifedata.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VisitDetectorTest {
    private val t0 = 1_765_000_000_000L
    private fun min(m: Int) = t0 + m * 60_000L

    // Two places roughly 2 km apart.
    private val home = 0.0 to 0.0
    private val gym = 0.018 to 0.0

    private fun stay(at: Pair<Double, Double>, fromMin: Int, toMin: Int, everyMin: Int = 2) =
        (fromMin..toMin step everyMin).map { GeoPoint(min(it), at.first + 0.00005 * (it % 3), at.second, 10f) }

    @Test
    fun `stay, move, stay gives visit, trip, visit`() {
        val drive = (1..9).map { GeoPoint(min(30 + it), 0.002 * it, 0.0, 8f, speedMps = 15f) }
        val pts = stay(home, 0, 30) + drive + stay(gym, 40, 100)
        val segs = VisitDetector().detect(pts)
        assertEquals(listOf("V", "T", "V"), segs.map { if (it is VisitSegment) "V" else "T" })
        val trip = segs[1] as TripSegment
        assertEquals(TravelMode.DRIVING, trip.mode)
        assertTrue(trip.distanceM in 1_800.0..2_300.0, "distance ${trip.distanceM}")
        assertTrue(segs[2].startMs in min(39)..min(40))
    }

    @Test
    fun `gap with no fixes while still is one visit`() {
        // The recorder turns GPS off while still, so a long silent gap is normal.
        val pts = stay(home, 0, 10) + stay(home, 300, 310)
        val segs = VisitDetector().detect(pts)
        assertEquals(1, segs.size)
        assertEquals(310 * 60_000L, segs[0].durationMs)
    }

    @Test
    fun `silent hours before leaving count as the stay, not the trip`() {
        // Fixes at home for 10 minutes, then nothing for hours until the drive away starts.
        val drive = (0..8).map { GeoPoint(min(300 + it), 0.002 * (it + 1), 0.0, 8f, speedMps = 15f) }
        val segs = VisitDetector().detect(stay(home, 0, 10) + drive + stay(gym, 310, 360))
        assertEquals(listOf("V", "T", "V"), segs.map { if (it is VisitSegment) "V" else "T" })
        assertTrue(segs[0].endMs >= min(298), "home visit ended at ${(segs[0].endMs - t0) / 60_000} min")
        assertTrue(segs[1].durationMs < 15 * 60_000L, "trip lasted ${segs[1].durationMs / 60_000} min")
    }

    @Test
    fun `first and last steps of a walk from home count as the walk`() {
        // Walk straight out 600 m and back, a fix every 30 s at ~1.4 m/s (about 42 m per fix).
        val step = 42.0 / 111_320
        val out = (1..14).map { GeoPoint(min(30) + it * 30_000L, home.first + step * it, 0.0, 8f, 1.4f) }
        val back = (13 downTo 1).mapIndexed { k, n -> GeoPoint(min(37) + (k + 1) * 30_000L, home.first + step * n, 0.0, 8f, 1.4f) }
        val segs = VisitDetector().detect(stay(home, 0, 30) + out + back + stay(home, 45, 90))
        assertEquals(listOf("V", "T", "V"), segs.map { if (it is VisitSegment) "V" else "T" })
        val walk = segs[1] as TripSegment
        assertTrue(walk.startMs <= min(30) + 30_000L, "walk started at ${(walk.startMs - t0) / 1000}s " + segs.joinToString { "${it::class.simpleName} ${(it.startMs - t0) / 1000}-${(it.endMs - t0) / 1000}" })
        assertTrue(walk.endMs >= min(44), "walk ended at ${(walk.endMs - t0) / 1000}s")
        assertTrue(walk.distanceM > 1_000, "walk was ${walk.distanceM} m")
    }

    @Test
    fun `wobble at the end of a stay stays in the visit`() {
        val wobble = listOf(60.0, 20.0, 70.0, 30.0).mapIndexed { k, m -> GeoPoint(min(31 + k), home.first + m / 111_320, 0.0, 30f) }
        val segs = VisitDetector().detect(stay(home, 0, 30) + wobble)
        assertEquals(1, segs.size)
    }

    @Test
    fun `short stop is not a visit`() {
        val pts = stay(home, 0, 20) + stay(gym, 40, 42, 1) + stay(home.first + 0.05 to 0.0, 60, 90)
        val visits = VisitDetector().detect(pts).filterIsInstance<VisitSegment>()
        assertEquals(2, visits.size)
    }

    @Test
    fun `inaccurate fixes are ignored`() {
        val pts = stay(home, 0, 30) + GeoPoint(min(15), 1.0, 1.0, 900f)
        assertEquals(1, VisitDetector().detect(pts).size)
    }

    @Test
    fun `one bad fix during an evening at home is not an outing`() {
        val bad = GeoPoint(min(61), 0.0018, 0.0, 100f) // 200 m off for a single fix
        val far = GeoPoint(min(91), 0.27, 0.0, 100f)   // 30 km away and back within two minutes
        val segs = VisitDetector().detect(stay(home, 0, 180) + bad + far)
        assertEquals(1, segs.size)
        assertEquals(min(180), (segs.single() as VisitSegment).endMs)
    }

    @Test
    fun `one fix from a real errand is kept`() {
        // 2 km there and back over 40 minutes, with a single fix at the far end.
        val segs = VisitDetector().detect(stay(home, 0, 60) + GeoPoint(min(80), gym.first, gym.second, 20f) + stay(home, 100, 180))
        assertTrue(segs.any { it is TripSegment && it.distanceM > 3_000 }, "$segs")
    }

    private val metre = 1 / 111_195.0

    /** On foot along a line of longitude, a good fix every 15 s, from [fromM] to [toM] metres north. */
    private fun walk(fromM: Double, toM: Double, startMin: Int, endMin: Int, speed: Float = 1.3f) =
        (startMin * 4..endMin * 4).map { q ->
            val k = (q - startMin * 4).toDouble() / ((endMin - startMin) * 4)
            GeoPoint(t0 + q * 15_000L, (fromM + (toM - fromM) * k) * metre, 0.0, 8f, speed)
        }

    private fun fixes(atM: Double, accuracyM: Float, vararg mins: Int) = mins.map { GeoPoint(min(it), atM * metre, 0.0, accuracyM) }

    @Test
    fun `poor fixes indoors after a walk don't move the stay down the street`() {
        val segs = VisitDetector().detect(walk(800.0, 0.0, 0, 10) + fixes(135.0, 110f, 12, 25, 39))
        val v = segs.last() as VisitSegment
        assertTrue(v.lat / metre < 45, "stay is ${v.lat / metre} m from the door")
        assertEquals(min(39), v.endMs)
    }

    @Test
    fun `a stay next door reached on foot is its own stay`() {
        // Home for an hour, 135 m up the street with GPS on, then only poor fixes, which happen to point back towards home.
        val segs = VisitDetector().detect(stay(home, 0, 60) + walk(0.0, 135.0, 61, 63) + fixes(40.0, 110f, 65, 80, 95)) { lat, _ -> lat / metre < 90 }
        val visits = segs.filterIsInstance<VisitSegment>()
        assertEquals(2, visits.size, "$segs")
        assertTrue(visits.last().lat / metre > 90, "$visits")
    }

    @Test
    fun `good fixes next door are believed`() {
        val segs = VisitDetector().detect(walk(800.0, 0.0, 0, 10) + fixes(160.0, 25f, 12, 25, 39))
        assertTrue((segs.last() as VisitSegment).lat / metre > 70, "$segs")
    }

    @Test
    fun `poor fixes at a known place count when GPS gave out short of it`() {
        val segs = VisitDetector().detect(walk(800.0, 140.0, 0, 10) + fixes(0.0, 110f, 12, 25, 39)) { lat, _ -> lat / metre < 90 }
        assertTrue((segs.last() as VisitSegment).lat / metre < 20, "$segs")
    }

    @Test
    fun `poor fixes after a drive aren't pulled back to the road`() {
        val segs = VisitDetector().detect(walk(6_000.0, 140.0, 0, 10, 10f) + fixes(0.0, 110f, 12, 25, 39))
        assertTrue((segs.last() as VisitSegment).lat / metre < 20, "$segs")
    }
}
