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
}
