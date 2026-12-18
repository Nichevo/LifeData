package app.lifedata.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HexBinTest {
    private val degPerM = 1.0 / 111_195.0
    private val lat0 = -36.85; private val lon0 = 174.76
    private fun at(n: Double, e: Double, ms: Long) = Dwell(lat0 + n * degPerM, lon0 + e * degPerM / Math.cos(Math.toRadians(lat0)), ms)

    @Test fun nearbyTimeSharesAHexAndRanksSpread() {
        val home = (0 until 10).map { at(it.toDouble(), 0.0, 10 * 3_600_000L) }  // 100 h within 10 m
        val shop = listOf(at(0.0, 500.0, 3_600_000L))
        val cafe = listOf(at(0.0, 1000.0, 1_800_000L))
        val hexes = HexBin.bin(home + shop + cafe, 75.0)
        assertEquals(3, hexes.size)
        val top = hexes.maxBy { it.ms }
        assertEquals(100 * 3_600_000L, top.ms)
        assertEquals(1.0, top.rank)
        // The shop is mid-ranked, not near zero, even with 1% of home's time.
        assertEquals(0.5, hexes.first { it.ms == 3_600_000L }.rank)
        assertTrue(hexes.all { it.corners.size == 6 })
        // A hex's corners sit about half its size from the centre.
        val c = top.centre; val d = Geo.distanceM(c.first, c.second, top.corners[0].first, top.corners[0].second)
        assertEquals(37.5, d, 1.0)
    }

    @Test fun routeTimeIsCapped() {
        val fixes = listOf(0L to (lat0 to lon0), 60_000L to (lat0 to lon0), 3_600_000L to (lat0 to lon0))
        assertEquals(listOf(60_000L, 5 * 60_000L), HexBin.alongRoute(fixes).map { it.ms })
    }
}
