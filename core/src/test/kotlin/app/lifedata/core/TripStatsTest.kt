package app.lifedata.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TripStatsTest {
    // A 3 km walk heading north at 5 km/h, a fix every 15 s, climbing 30 m then dropping 10 m.
    private val start = 1_700_000_000_000L
    private val stepS = 15
    private val n = (3.0 / 5.0 * 3600 / stepS).toInt()
    private val degPerM = 1.0 / 111_195.0
    private val pts = (0..n).map { i ->
        val m = i * 5.0 / 3.6 * stepS
        val elev = if (m < 2000) 10 + m / 2000 * 30 else 40 - (m - 2000) / 1000 * 10
        TrackPoint(start + i * stepS * 1000L, -36.85 + m * degPerM, 174.76, 8f, null, elev)
    }

    @Test fun distanceSpeedAndPace() {
        val s = TripStats.of(pts, start, start + n * stepS * 1000L)
        assertEquals(3000.0, s.distanceM, 30.0)
        assertEquals(5.0, s.movingSpeedKmh, 0.1)
        assertEquals("12:00", TripStats.pace(s.paceMinPerKm!!))
        assertEquals(3, s.splits.size)
        assertTrue(s.splits.all { it.ms in 700_000L..740_000L }, s.splits.toString())
    }

    @Test fun aPauseDoesNotWreckASplit() {
        // Same walk, but stood still for 2 hours at 1.5 km.
        val pause = 2 * 3_600_000L
        val paused = pts.map { p -> if (p.lat > -36.85 + 1500 * degPerM) p.copy(timeMs = p.timeMs + pause) else p }
        val s = TripStats.of(paused, start, start + n * stepS * 1000L + pause)
        assertTrue(s.splits.all { it.ms in 700_000L..740_000L }, s.splits.toString())
    }

    @Test fun climbIgnoresNoise() {
        val noisy = pts.mapIndexed { i, p -> p.copy(elevM = p.elevM!! + if (i % 2 == 0) 1.5 else -1.5) }
        val s = TripStats.of(noisy, start, start + n * stepS * 1000L)
        assertEquals(30.0, s.gainM!!, 4.0)
        assertEquals(10.0, s.lossM!!, 4.0)
    }

    @Test fun noElevationMeansNoClimb() {
        val s = TripStats.of(pts.map { it.copy(elevM = null) }, start, start + n * stepS * 1000L)
        assertEquals(null, s.gainM)
        assertTrue(s.elevation.isEmpty())
    }

    @Test fun aLongSilenceCountsWhenYouCoveredGround() {
        // GPS lost for 20 minutes in the middle of a drive at 60 km/h.
        fun drive(gap: Boolean) = (0..240).filter { !gap || it !in 81..159 }
            .map { TrackPoint(start + it * 15_000L, -36.85 + it * 250 * degPerM, 174.76, 8f, null, null) }
        val s = TripStats.of(drive(gap = true), start, start + 240 * 15_000L)
        assertEquals(60.0, s.movingSpeedKmh, 1.0)
        assertTrue(s.splits.all { it.ms in 55_000L..65_000L }, s.splits.toString())
    }
}
