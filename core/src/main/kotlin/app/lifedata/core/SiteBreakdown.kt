package app.lifedata.core

/** A named zone inside a bordered place, e.g. "Desk" inside "Work". */
data class Zone(val name: String, val area: List<Pair<Double, Double>>)

data class SiteWalk(val startMs: Long, val endMs: Long, val distanceM: Double, val route: List<Pair<Double, Double>>)

data class SiteResult(
    /** Time in each zone, by name, in the order the zones were given. */
    val zoneMs: Map<String, Long>,
    /** Time on the site but in no zone (or where the phone couldn't tell). */
    val elsewhereMs: Long,
    val walks: List<SiteWalk>,
) {
    val walkMs get() = walks.sumOf { it.endMs - it.startMs }
    val walkM get() = walks.sumOf { it.distanceM }
}

/**
 * Splits one long stay on a large site into walks around the site, time in each zone (a desk,
 * say), and time elsewhere. Phones locate poorly indoors, so a still period is placed by the
 * best fixes only, and the point where you stopped walking counts most.
 */
object SiteBreakdown {
    private const val MOVE_MPS = 0.6        // ~2 km/h: slower than this is shuffling about, not walking
    private const val MAX_PAIR_GAP_MS = 120_000L
    private const val JOIN_GAP_MS = 90_000L
    private const val MIN_WALK_M = 60.0
    private const val USABLE_ACCURACY_M = 40f

    fun of(points: List<TrackPoint>, startMs: Long, endMs: Long, zones: List<Zone>): SiteResult {
        val pts = points.filter { it.timeMs in startMs..endMs }.sortedBy { it.timeMs }
        val good = pts.filter { it.accuracyM <= 50f }

        // 1. Walks: runs of good fixes close in time, moving at walking pace or faster.
        val walks = mutableListOf<SiteWalk>()
        var run = mutableListOf<TrackPoint>()
        fun closeRun() {
            if (run.size >= 2) {
                val d = run.zipWithNext { a, b -> Geo.distanceM(a.lat, a.lon, b.lat, b.lon) }.sum()
                if (d >= MIN_WALK_M) walks += SiteWalk(run.first().timeMs, run.last().timeMs, d, run.map { it.lat to it.lon })
            }
            run = mutableListOf()
        }
        for ((a, b) in good.zipWithNext()) {
            val dt = b.timeMs - a.timeMs
            val moving = dt in 1..MAX_PAIR_GAP_MS && Geo.distanceM(a.lat, a.lon, b.lat, b.lon) / (dt / 1000.0) >= MOVE_MPS
            if (moving) {
                if (run.isNotEmpty() && a.timeMs - run.last().timeMs > JOIN_GAP_MS) closeRun()
                if (run.isEmpty() || run.last() != a) run += a
                run += b
            }
        }
        closeRun()

        // 2. Still periods between walks: vote on the zone with usable fixes.
        val zoneMs = LinkedHashMap<String, Long>().apply { zones.forEach { put(it.name, 0L) } }
        var elsewhere = 0L
        var cursor = startMs
        var arrival: TrackPoint? = pts.firstOrNull { it.accuracyM <= USABLE_ACCURACY_M }
        val periods = mutableListOf<Triple<Long, Long, TrackPoint?>>()
        for (w in walks) {
            if (w.startMs > cursor) periods += Triple(cursor, w.startMs, arrival)
            cursor = maxOf(cursor, w.endMs)
            arrival = good.lastOrNull { it.timeMs <= w.endMs }
        }
        if (endMs > cursor) periods += Triple(cursor, endMs, arrival)

        for ((s, e, arrivedAt) in periods) {
            val votes = HashMap<String?, Double>()
            arrivedAt?.let { votes.merge(zoneOf(it, zones), 3.0, Double::plus) }
            pts.filter { it.timeMs in s..e && it.accuracyM <= USABLE_ACCURACY_M }
                .forEach { votes.merge(zoneOf(it, zones), 1.0, Double::plus) }
            val winner = votes.maxByOrNull { it.value }?.key
            if (winner != null) zoneMs[winner] = (zoneMs[winner] ?: 0) + (e - s) else elsewhere += e - s
        }
        return SiteResult(zoneMs, elsewhere, walks)
    }

    /** The zone a fix is in, allowing for some of its inaccuracy (up to 15 m). */
    private fun zoneOf(p: TrackPoint, zones: List<Zone>): String? =
        zones.firstOrNull { z -> z.area.size >= 3 && (Area.contains(z.area, p.lat, p.lon) || Area.distanceToEdgeM(z.area, p.lat, p.lon) <= minOf(p.accuracyM.toDouble(), 15.0)) }?.name

    /** Stored on a place as "Name=lat,lon;lat,lon|Other=…". */
    fun encode(zones: List<Zone>) = zones.joinToString("|") { z -> clean(z.name) + "=" + Area.encode(z.area) }
    fun decode(s: String?): List<Zone> = s?.split("|")?.mapNotNull { part ->
        val i = part.indexOf('=')
        if (i <= 0) null else Area.decode(part.substring(i + 1))?.let { Zone(part.substring(0, i), it) }
    }.orEmpty()
    fun clean(name: String) = name.replace("|", " ").replace("=", " ").trim().ifBlank { "Zone" }
}
