package app.lifedata.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sqrt

/** Time spent at one spot: a stay at a place, or a stretch along a route. */
data class Dwell(val lat: Double, val lon: Double, val ms: Long)

/** One hexagon of the heatmap. [rank] is 0..1 among all hexes shown, so colours spread evenly. */
data class HexCell(val centre: Pair<Double, Double>, val corners: List<Pair<Double, Double>>, val ms: Long, val rank: Double)

/**
 * Bins time into flat-topped hexagons [sizeM] across (corner to corner), in a flat projection
 * around a fixed latitude so a hex keeps its shape and id wherever you look.
 * Colouring is by rank rather than raw time, so one place where you spend most of your life
 * (home) doesn't make everywhere else look empty.
 */
object HexBin {
    private const val M_PER_DEG = 111_195.0

    fun bin(dwells: List<Dwell>, sizeM: Double): List<HexCell> {
        if (dwells.isEmpty()) return emptyList()
        val lat0 = Math.round(dwells.map { it.lat }.average()).toDouble() // whole degree: stable between calls
        val k = cos(Math.toRadians(lat0))
        val r = sizeM / 2 // circumradius
        val totals = HashMap<Pair<Int, Int>, Long>()
        for (d in dwells) {
            if (d.ms <= 0) continue
            val x = d.lon * M_PER_DEG * k; val y = d.lat * M_PER_DEG
            totals.merge(axial(x, y, r), d.ms, Long::plus)
        }
        val sorted = totals.entries.sortedBy { it.value }
        val n = sorted.size
        return sorted.mapIndexed { i, (key, ms) ->
            val (cx, cy) = centre(key, r)
            val corners = (0 until 6).map { c ->
                val a = Math.toRadians(60.0 * c)
                val px = cx + r * cos(a); val py = cy + r * kotlin.math.sin(a)
                py / M_PER_DEG to px / (M_PER_DEG * k)
            }
            HexCell(cy / M_PER_DEG to cx / (M_PER_DEG * k), corners, ms, if (n == 1) 1.0 else i.toDouble() / (n - 1))
        }
    }

    /** Spreads a route's time along it: each fix gets the time until the next (capped). */
    fun alongRoute(fixes: List<Pair<Long, Pair<Double, Double>>>, capMs: Long = 5 * 60_000L): List<Dwell> =
        fixes.sortedBy { it.first }.zipWithNext { a, b -> Dwell(a.second.first, a.second.second, (b.first - a.first).coerceIn(0, capMs)) }

    // Flat-topped hex grid, axial coordinates (q, r).
    private fun axial(x: Double, y: Double, size: Double): Pair<Int, Int> {
        val q = (2.0 / 3 * x) / size
        val rr = (-1.0 / 3 * x + sqrt(3.0) / 3 * y) / size
        return roundAxial(q, rr)
    }

    private fun centre(key: Pair<Int, Int>, size: Double): Pair<Double, Double> {
        val (q, rr) = key
        return size * 1.5 * q to size * sqrt(3.0) * (rr + q / 2.0)
    }

    private fun roundAxial(q: Double, r: Double): Pair<Int, Int> {
        val s = -q - r
        var rq = round(q); var rr = round(r); val rs = round(s)
        val dq = abs(rq - q); val dr = abs(rr - r); val ds = abs(rs - s)
        if (dq > dr && dq > ds) rq = -rr - rs else if (dr > ds) rr = -rq - rs
        return rq.toInt() to rr.toInt()
    }
}
