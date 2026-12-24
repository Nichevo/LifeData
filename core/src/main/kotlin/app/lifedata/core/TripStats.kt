package app.lifedata.core

import kotlin.math.abs
import kotlin.math.max

/** One recorded fix along a trip. [elevM] is metres above sea level when known. */
data class TrackPoint(val timeMs: Long, val lat: Double, val lon: Double, val accuracyM: Float, val speedMps: Float?, val elevM: Double?)

/** A point on a chart: distance along the trip (km) against a value. */
data class ChartPoint(val km: Double, val value: Double)

data class Split(val km: Int, val ms: Long, val elevChangeM: Double, val partialKm: Double = 1.0)

data class TripStatsResult(
    val distanceM: Double,
    val durationMs: Long,
    val movingMs: Long,
    val avgSpeedKmh: Double,
    val movingSpeedKmh: Double,
    val maxSpeedKmh: Double,
    /** Minutes per km while moving, for walks and runs. */
    val paceMinPerKm: Double?,
    val gainM: Double?,
    val lossM: Double?,
    val minElevM: Double?,
    val maxElevM: Double?,
    val elevation: List<ChartPoint>,
    val speed: List<ChartPoint>,
    val splits: List<Split>,
    val route: List<Pair<Double, Double>>,
)

data class Heights(val values: List<Double?>, val fromTerrain: Boolean)

/**
 * Works out distance, speed, pace, climb and km splits for one trip from its GPS fixes.
 * Rough fixes are dropped, speed is smoothed over a short window, and climb counts only
 * changes of 3 m or more so GPS noise doesn't add up to a mountain.
 */
object TripStats {
    private const val MAX_ACCURACY_M = 50f
    private const val MOVING_KMH = 1.0
    private const val CLIMB_THRESHOLD_M = 3.0
    private const val GAP_MS = 10 * 60_000L
    private const val GAP_M = 500.0
    private const val WALKING_MPS = 1.2

    fun of(raw: List<TrackPoint>, startMs: Long, endMs: Long): TripStatsResult {
        val pts = raw.filter { it.timeMs in startMs..endMs && it.accuracyM <= MAX_ACCURACY_M }.sortedBy { it.timeMs }
            .ifEmpty { raw.filter { it.timeMs in startMs..endMs }.sortedBy { it.timeMs } }
        val duration = endMs - startMs
        if (pts.size < 2) return TripStatsResult(0.0, duration, 0, 0.0, 0.0, 0.0, null, null, null, null, null, emptyList(), emptyList(), emptyList(), pts.map { it.lat to it.lon })

        // Distance along the trip at each point.
        val along = DoubleArray(pts.size)
        for (i in 1 until pts.size) along[i] = along[i - 1] + Geo.distanceM(pts[i - 1].lat, pts[i - 1].lon, pts[i].lat, pts[i].lon)
        val dist = along.last()

        // Speed at each point: the phone's reading when it has one, else distance over time, smoothed.
        val rawSpeed = DoubleArray(pts.size) { i ->
            pts[i].speedMps?.toDouble()?.times(3.6) ?: if (i == 0) 0.0 else {
                val dt = (pts[i].timeMs - pts[i - 1].timeMs) / 3_600_000.0
                if (dt <= 0) 0.0 else (along[i] - along[i - 1]) / 1000 / dt
            }
        }
        val speed = DoubleArray(pts.size) { i -> (max(0, i - 1)..minOf(pts.size - 1, i + 1)).map { rawSpeed[it] }.average() }

        // Time spent moving between each fix and the one before. A long silence might have been a stop,
        // but if you covered real ground during it (a tunnel, or GPS lost for a while) it counts too,
        // up to the time it would take on foot. Otherwise the distance has no time to go with it.
        val movingMs = LongArray(pts.size) { i ->
            if (i == 0) return@LongArray 0L
            val dt = pts[i].timeMs - pts[i - 1].timeMs
            val m = along[i] - along[i - 1]
            when {
                dt <= 0 -> 0L
                dt >= GAP_MS -> if (m >= GAP_M) minOf(dt, (m / WALKING_MPS * 1000).toLong()) else 0L
                else -> if (m / 1000 / (dt / 3_600_000.0) >= MOVING_KMH) dt else 0L
            }
        }
        val moving = movingMs.sum()
        val hours = duration / 3_600_000.0
        val movingHours = moving / 3_600_000.0
        val movingKmh = if (movingHours > 0) dist / 1000 / movingHours else 0.0

        // Elevation, smoothed, with climb counted past a small threshold.
        val elevIdx = pts.indices.filter { pts[it].elevM != null }
        var gain: Double? = null; var loss: Double? = null
        val smoothElev = DoubleArray(pts.size) { Double.NaN }
        if (elevIdx.size >= 2) {
            elevIdx.forEachIndexed { k, i ->
                val win = elevIdx.subList(max(0, k - 2), minOf(elevIdx.size, k + 3))
                smoothElev[i] = win.map { pts[it].elevM!! }.average()
            }
            var g = 0.0; var l = 0.0
            var ref = smoothElev[elevIdx.first()]
            elevIdx.forEach { i ->
                val d = smoothElev[i] - ref
                if (abs(d) >= CLIMB_THRESHOLD_M) { if (d > 0) g += d else l -= d; ref = smoothElev[i] }
            }
            gain = g; loss = l
        }
        val elevs = elevIdx.map { smoothElev[it] }

        // Whole-km splits, plus the part km at the end. Each split counts moving time only, so a
        // stop (or a pause you joined into the trip) doesn't turn one km into a 10-hour "pace".
        val splits = ArrayList<Split>()
        var kmStartIdx = 0
        var nextKm = 1000.0
        var acc = 0L
        for (i in 1 until pts.size) {
            val seg = along[i] - along[i - 1]
            var from = 0.0 // fraction of this pair already counted
            while (along[i] >= nextKm) {
                val f = ((nextKm - along[i - 1]) / seg.coerceAtLeast(1e-9)).coerceIn(from, 1.0)
                acc += (movingMs[i] * (f - from)).toLong()
                splits += Split(splits.size + 1, acc, elevDelta(smoothElev, kmStartIdx, i))
                acc = 0; from = f
                kmStartIdx = i
                nextKm += 1000
            }
            acc += (movingMs[i] * (1 - from)).toLong()
        }
        val rest = (dist - (nextKm - 1000)) / 1000
        if (rest >= 0.1) splits += Split(splits.size + 1, acc, elevDelta(smoothElev, kmStartIdx, pts.size - 1), rest)

        val walkingPace = if (movingKmh > 0.5) 60.0 / movingKmh else null
        return TripStatsResult(
            distanceM = dist,
            durationMs = duration,
            movingMs = moving,
            avgSpeedKmh = if (hours > 0) dist / 1000 / hours else 0.0,
            movingSpeedKmh = movingKmh,
            maxSpeedKmh = speed.maxOrNull() ?: 0.0,
            paceMinPerKm = walkingPace,
            gainM = gain, lossM = loss,
            minElevM = elevs.minOrNull(), maxElevM = elevs.maxOrNull(),
            elevation = elevIdx.map { ChartPoint(along[it] / 1000, smoothElev[it]) },
            speed = pts.indices.map { ChartPoint(along[it] / 1000, speed[it]) },
            splits = splits,
            route = pts.map { it.lat to it.lon },
        )
    }

    /**
     * The heights to use for a trip: from the terrain map when they cover it from end to end
     * (long trips are only sampled), else from GPS. Never a mix, because the two can differ by
     * tens of metres and switching between them would look like climbing.
     */
    fun heights(terrain: List<Double?>, gps: List<Double?>): Heights {
        val known = terrain.indices.filter { terrain[it] != null }
        val widest = (listOf(-1) + known + listOf(terrain.size)).zipWithNext { a, b -> b - a }.maxOrNull() ?: 0
        val covers = known.size >= 2 && widest <= maxOf(2, terrain.size / 5)
        return when {
            covers -> Heights(terrain, true)
            gps.count { it != null } >= 2 -> Heights(gps, false)
            else -> Heights(terrain, true)
        }
    }

    private fun elevDelta(e: DoubleArray, from: Int, to: Int): Double {
        val a = (from..to).firstOrNull { !e[it].isNaN() } ?: return 0.0
        val b = (to downTo from).firstOrNull { !e[it].isNaN() } ?: return 0.0
        return e[b] - e[a]
    }

    /** "5:42" from minutes per km. */
    fun pace(minPerKm: Double): String {
        val secs = (minPerKm * 60).toLong()
        return "%d:%02d".format(secs / 60, secs % 60)
    }
}
