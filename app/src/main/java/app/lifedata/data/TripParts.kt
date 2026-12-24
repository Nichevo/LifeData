package app.lifedata.data

import app.lifedata.core.Geo
import app.lifedata.core.GeoPoint
import app.lifedata.core.Span
import app.lifedata.core.Spans
import app.lifedata.core.TravelMode
import app.lifedata.core.TravelModes

/**
 * Cutting trips, so that part of one can give way to something you've said happened then without
 * the rest being lost.
 */
internal object TripParts {
    /** What's left either side is only worth keeping as a trip of its own from this size up. */
    private const val MIN_MS = 3 * 60_000L
    private const val MIN_M = 100.0
    private const val MAX_ACCURACY_M = 150f

    fun worthKeeping(part: Span, distanceM: Double) = part.ms >= MIN_MS && distanceM >= MIN_M

    /** The type of a journey, from what the phone's activity sensor said near it and from its speed. */
    fun modeOf(span: Span, distanceM: Double, points: List<GeoPoint>, activities: List<ActivityEntity>): TravelMode {
        // Only an activity change near this trip counts; an old "in vehicle" from hours ago doesn't.
        val near = activities.filter { it.entering && it.timeMs in (span.startMs - 10 * 60_000)..span.endMs }.map { it.timeMs to modeFor(it.type) }
        return TravelModes.decide(TravelModes.mainActivity(near, span.startMs, span.endMs), distanceM, span.ms, points)
    }

    private fun modeFor(type: String) = when (type) {
        "WALKING", "ON_FOOT" -> TravelMode.WALKING
        "RUNNING" -> TravelMode.RUNNING
        "ON_BICYCLE" -> TravelMode.CYCLING
        "IN_VEHICLE" -> TravelMode.DRIVING
        else -> null
    }

    /**
     * Cuts [t] back to the parts of it outside [taken], sharing its distance out by its fixes (or by
     * time, once those are gone). A trip wholly inside is removed when [dropCovered]. Call with
     * [dataLock] held.
     */
    suspend fun cut(db: AppDatabase, t: TripEntity, taken: List<Span>, dropCovered: Boolean) {
        val parts = Spans.subtract(t.span, taken)
        if (parts == listOf(t.span)) return
        if (parts.isEmpty()) { if (dropCovered) db.trips().delete(t.id); return }
        val points = db.points().between(t.startMs, t.endMs + 1).filter { it.source != TripEntity.MILEAGE && it.accuracyM <= MAX_ACCURACY_M }
            .map { GeoPoint(it.timeMs, it.lat, it.lon, it.accuracyM, it.speedMps) }
        val whole = Geo.pathLengthM(points, t.span)
        val auto = t.source == "auto"
        val activities = if (auto) db.activities().between(t.startMs - 10 * 60_000L, t.endMs) else emptyList()
        val rows = parts.mapNotNull { p ->
            val distanceM = t.distanceM * if (whole > 0) Geo.pathLengthM(points, p) / whole else p.ms.toDouble() / t.span.ms
            val during = points.filter { it.timeMs in p.startMs..p.endMs }
            // What's left can be another kind of journey: the walk in from the car, say. A type you chose stays.
            val mode = if (auto && during.size >= 2) modeOf(p, distanceM, during, activities).name else t.mode
            t.copy(id = 0, startMs = p.startMs, endMs = p.endMs, distanceM = distanceM, mode = mode).takeIf { !auto || worthKeeping(p, distanceM) }
        }
        if (rows.isEmpty()) { db.trips().delete(t.id); return }
        db.trips().update(rows.first().copy(id = t.id))
        db.trips().insertAll(rows.drop(1).map { it.copy(pauses = null) })
    }
}
