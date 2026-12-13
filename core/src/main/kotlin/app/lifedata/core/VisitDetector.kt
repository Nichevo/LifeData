package app.lifedata.core

/**
 * Turns a time-ordered stream of location fixes into visits (stays) and trips.
 *
 * A visit is a run of fixes that all fall within [stayRadiusM] of their running centre
 * for at least [minStayMs]. Gaps in recording are common (the recorder deliberately
 * switches GPS off while you are still), so a gap is treated as part of the visit as
 * long as the next fix is still within the radius.
 */
class VisitDetector(
    private val stayRadiusM: Double = 100.0,
    private val minStayMs: Long = 5 * 60_000L,
    /** Fixes less accurate than this are ignored. */
    private val maxAccuracyM: Float = 150f,
    /** A silence this long at the start of a trip means the stay lasted into it. */
    private val departureGapMs: Long = 10 * 60_000L,
) {
    fun detect(input: List<GeoPoint>): List<Segment> {
        val points = input.filter { it.accuracyM <= maxAccuracyM }.sortedBy { it.timeMs }
        if (points.isEmpty()) return emptyList()

        val segments = mutableListOf<Segment>()
        val tripBuffer = mutableListOf<GeoPoint>()
        var i = 0
        while (i < points.size) {
            val cluster = growCluster(points, i)
            val stayMs = cluster.last().timeMs - cluster.first().timeMs
            if (stayMs >= minStayMs) {
                val (head, core, tail) = splitEdges(cluster)
                tripBuffer += head // walking up to the door is part of the trip
                flushTrip(tripBuffer, endPoint = core.first(), into = segments)
                segments += toVisit(core)
                tripBuffer.clear()
                tripBuffer += core.last() // trip starts where the visit ended
                tripBuffer += tail        // ...including the first steps away
                i += cluster.size
            } else {
                tripBuffer += points[i]
                i++
            }
        }
        // Trailing movement with no visit after it is still a trip in progress.
        if (tripBuffer.size >= 2) flushTrip(tripBuffer, endPoint = null, into = segments)
        return mergeAdjacentVisits(closeDepartureGaps(segments))
    }

    /**
     * While you sit still the recorder saves few or no fixes, so the last fix at a place can be
     * long before you actually left. When a trip starts with a long silent gap, assume you stayed
     * until shortly before the first fix of the trip (allowing time to cover that distance).
     */
    private fun closeDepartureGaps(segments: List<Segment>): List<Segment> {
        val out = segments.toMutableList()
        for (k in 0 until out.size - 1) {
            val v = out[k] as? VisitSegment ?: continue
            val t = out[k + 1] as? TripSegment ?: continue
            if (t.points.size < 2) continue
            val a = t.points[0]; val b = t.points[1]
            if (b.timeMs - a.timeMs <= departureGapMs) continue
            val travelMs = (Geo.distanceM(a, b) / 3.0 * 1000).toLong().coerceAtLeast(60_000L)
            val leftAt = (b.timeMs - travelMs).coerceIn(v.endMs, b.timeMs)
            out[k] = v.copy(endMs = leftAt)
            val rest = listOf(a.copy(timeMs = leftAt)) + t.points.drop(1)
            out[k + 1] = t.copy(startMs = leftAt, distanceM = Geo.pathLengthM(rest),
                mode = TravelModes.guess(Geo.pathLengthM(rest), t.endMs - leftAt, rest), points = rest)
        }
        return out
    }

    private fun growCluster(points: List<GeoPoint>, start: Int): List<GeoPoint> {
        var latSum = points[start].lat
        var lonSum = points[start].lon
        var end = start + 1
        while (end < points.size) {
            val n = end - start
            val cLat = latSum / n
            val cLon = lonSum / n
            val p = points[end]
            if (Geo.distanceM(cLat, cLon, p.lat, p.lon) > stayRadiusM) break
            latSum += p.lat
            lonSum += p.lon
            end++
        }
        return points.subList(start, end)
    }

    /**
     * The stay radius is generous so GPS wobble doesn't break a visit, but that also swallows the
     * first and last ~100 m of a walk. Peel off the edges of a cluster that show steady movement
     * away from (or towards) the centre, so they count as travel. Random wobble isn't steady, so
     * it stays part of the visit.
     */
    private fun splitEdges(cluster: List<GeoPoint>): Triple<List<GeoPoint>, List<GeoPoint>, List<GeoPoint>> {
        if (cluster.size < 4) return Triple(emptyList(), cluster, emptyList())
        // Median, not mean, so the walk-away points themselves don't pull the centre out.
        val cLat = cluster.map { it.lat }.sorted()[cluster.size / 2]
        val cLon = cluster.map { it.lon }.sorted()[cluster.size / 2]
        fun d(p: GeoPoint) = Geo.distanceM(cLat, cLon, p.lat, p.lon)
        fun near(p: GeoPoint) = d(p) <= maxOf(35.0, p.accuracyM.toDouble())
        fun steadyAway(run: List<GeoPoint>): Boolean { // run is in order of moving outwards
            if (run.size < 2) return false
            val ds = run.map(::d)
            val rising = ds.zipWithNext().count { (a, b) -> b >= a - 5 }
            return ds.last() >= 50 && ds.last() > ds.first() + 15 && rising >= (ds.size - 1) * 0.7
        }
        var tailStart = cluster.size
        while (tailStart > 0 && !near(cluster[tailStart - 1])) tailStart--
        val tail = cluster.subList(tailStart, cluster.size).takeIf { steadyAway(it) } ?: emptyList()
        var headEnd = 0
        while (headEnd < cluster.size - tail.size && !near(cluster[headEnd])) headEnd++
        val head = cluster.subList(0, headEnd).takeIf { steadyAway(it.reversed()) } ?: emptyList()
        val core = cluster.subList(head.size, cluster.size - tail.size)
        if (core.isEmpty() || core.last().timeMs - core.first().timeMs < minStayMs) return Triple(emptyList(), cluster, emptyList())
        return Triple(head, core, tail)
    }

    private fun toVisit(cluster: List<GeoPoint>): VisitSegment {
        // Weight by accuracy so one poor fix doesn't drag the centre.
        var wSum = 0.0; var lat = 0.0; var lon = 0.0
        for (p in cluster) {
            val w = 1.0 / (p.accuracyM.coerceAtLeast(5f).toDouble())
            wSum += w; lat += p.lat * w; lon += p.lon * w
        }
        lat /= wSum; lon /= wSum
        val radius = cluster.map { Geo.distanceM(lat, lon, it.lat, it.lon) }.sorted()
            .let { it[(it.size * 0.9).toInt().coerceAtMost(it.size - 1)] }
        return VisitSegment(cluster.first().timeMs, cluster.last().timeMs, lat, lon, radius, cluster.size)
    }

    private fun flushTrip(buffer: List<GeoPoint>, endPoint: GeoPoint?, into: MutableList<Segment>) {
        val pts = if (endPoint != null) buffer + endPoint else buffer
        if (pts.size < 2) return
        val start = pts.first().timeMs
        val end = pts.last().timeMs
        if (end <= start) return
        val dist = Geo.pathLengthM(pts)
        into += TripSegment(start, end, dist, TravelModes.guess(dist, end - start, pts), pts)
    }

    private fun mergeAdjacentVisits(segments: List<Segment>): List<Segment> {
        val out = mutableListOf<Segment>()
        for (s in segments) {
            val prev = out.lastOrNull()
            if (prev is VisitSegment && s is VisitSegment &&
                Geo.distanceM(prev.lat, prev.lon, s.lat, s.lon) <= stayRadiusM
            ) {
                out[out.lastIndex] = prev.copy(endMs = s.endMs, pointCount = prev.pointCount + s.pointCount)
            } else if (prev is VisitSegment && s is TripSegment && s.distanceM < stayRadiusM / 2) {
                // A tiny "trip" is GPS jitter at the same place: fold it into the visit.
                out[out.lastIndex] = prev.copy(endMs = s.endMs)
            } else {
                out += s
            }
        }
        return out
    }
}

object TravelModes {
    /** Rough guess from speed, used when Android's activity recognition gave no answer. */
    fun guess(distanceM: Double, durationMs: Long, points: List<GeoPoint>): TravelMode {
        if (durationMs <= 0) return TravelMode.UNKNOWN
        val avg = distanceM / (durationMs / 1000.0)
        val top = points.mapNotNull { it.speedMps }.maxOrNull()?.toDouble() ?: avg
        return when {
            avg > 50 || top > 80 -> TravelMode.FLYING
            avg > 7 || top > 12 -> TravelMode.DRIVING
            avg > 2.5 -> TravelMode.CYCLING
            avg > 0.3 -> TravelMode.WALKING
            else -> TravelMode.UNKNOWN
        }
    }

    /**
     * Combines Android's activity label with what the speed says. The label wins unless the
     * speed plainly disagrees: a 3 km/h "drive" is a walk, and a 40 km/h "walk" is a drive.
     */
    fun decide(activity: TravelMode?, distanceM: Double, durationMs: Long, points: List<GeoPoint>): TravelMode {
        val bySpeed = guess(distanceM, durationMs, points)
        if (activity == null || bySpeed == TravelMode.FLYING) return bySpeed
        val avgKmh = if (durationMs > 0) distanceM / (durationMs / 3_600_000.0) / 1000 else 0.0
        val topKmh = (points.mapNotNull { it.speedMps }.maxOrNull()?.toDouble() ?: 0.0) * 3.6
        return when (activity) {
            TravelMode.DRIVING, TravelMode.BUS, TravelMode.TRAIN ->
                if (avgKmh < 7 && topKmh < 20) (if (avgKmh > 0.3) TravelMode.WALKING else bySpeed) else activity
            TravelMode.WALKING, TravelMode.RUNNING ->
                if (avgKmh > 20) bySpeed else if (activity == TravelMode.WALKING && avgKmh in 7.5..20.0 && topKmh < 25) TravelMode.RUNNING else activity
            TravelMode.CYCLING -> if (avgKmh > 45) bySpeed else if (avgKmh < 4) TravelMode.WALKING else activity
            else -> activity
        }
    }
}
