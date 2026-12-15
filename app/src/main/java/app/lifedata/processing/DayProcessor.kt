package app.lifedata.processing

import app.lifedata.core.Area
import app.lifedata.core.AutoCategorise
import app.lifedata.core.GeoPoint
import app.lifedata.core.GoogleTimelineImport
import app.lifedata.core.ImportResult
import app.lifedata.core.KnownPlace
import app.lifedata.core.PlaceMatcher
import app.lifedata.core.TravelMode
import app.lifedata.core.TravelModes
import app.lifedata.core.TripSegment
import app.lifedata.core.VisitDetector
import app.lifedata.core.VisitSegment
import app.lifedata.data.AppDatabase
import app.lifedata.data.PlaceEntity
import app.lifedata.data.PointEntity
import app.lifedata.data.TripEntity
import app.lifedata.data.VisitEntity
import java.time.Instant
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId

/**
 * Re-runs visit detection over recent raw points and rewrites the automatic visits and
 * trips for that window. Visits the user edited are locked and left alone.
 */
class DayProcessor(private val db: AppDatabase, private val zone: ZoneId = ZoneId.systemDefault()) {
    companion object { private val lock = kotlinx.coroutines.sync.Mutex() }
    private val detector = VisitDetector()

    /**
     * Arriving, the 10-minute refresh, opening the app and a manual re-check can all ask for
     * processing at once. Run one at a time, or two runs each delete and re-add the same day
     * and leave every visit and trip twice.
     */
    suspend fun processWindow(fromMs: Long, toMs: Long) = lock.withLock {
        processLocked(fromMs, toMs)
        removeDuplicates(fromMs - 2 * 86_400_000L, toMs)
    }

    /** Clears copies left by overlapping runs in earlier builds: same times and place, keep one. */
    private suspend fun removeDuplicates(fromMs: Long, toMs: Long) {
        db.visits().betweenNow(fromMs, toMs).groupBy { Triple(it.startMs, it.endMs, it.placeId) }.values
            .filter { it.size > 1 }.forEach { copies ->
                val keep = copies.firstOrNull { it.locked || it.note != null || it.categoryOverrideId != null } ?: copies.minBy { it.id }
                copies.filter { it.id != keep.id }.forEach { db.visits().delete(it.id) }
            }
        db.trips().betweenNow(fromMs, toMs).groupBy { Triple(it.startMs, it.endMs, it.externalId) }.values
            .filter { it.size > 1 }.forEach { copies ->
                val keep = copies.firstOrNull { it.source != "auto" } ?: copies.minBy { it.id }
                copies.filter { it.id != keep.id }.forEach { db.trips().delete(it.id) }
            }
    }

    private suspend fun processLocked(fromMs: Long, toMs: Long) {
        // Start a little earlier so a visit that began before the window is seen whole.
        val pad = 6 * 3_600_000L
        // Also reach back to the start of an automatic visit still open at that point, so a
        // long stay is re-detected whole instead of being cut in two.
        // The same goes for the last stay before the window (e.g. arriving home last evening when
        // the phone then went quiet overnight): include it so the night isn't lost.
        val edge = fromMs - pad
        val reachBack = db.visits().betweenNow(edge - 24 * 3_600_000L, edge + 1)
            .filter { !it.locked && it.source == "auto" }.maxByOrNull { it.endMs }?.startMs ?: edge
        val raw = db.points().between(minOf(reachBack, fromMs - pad), toMs)
        if (raw.isEmpty()) return
        val points = raw.map { GeoPoint(it.timeMs, it.lat, it.lon, it.accuracyM, it.speedMps) }
        val segments = detector.detect(points)
        val firstStart = segments.firstOrNull()?.startMs ?: return

        val locked = db.visits().betweenNow(firstStart, toMs).filter { it.locked }
        db.visits().deleteAutoBetween(firstStart, toMs)
        db.trips().deleteAutoBetween(firstStart, toMs)
        val manualTrips = db.trips().betweenNow(firstStart, toMs)

        val places = db.places().allNow().toMutableList()
        val activities = db.activities().between(firstStart - pad, toMs)
        val visits = mutableListOf<VisitEntity>()
        val trips = mutableListOf<TripEntity>()
        for (s in segments) {
            when (s) {
                is VisitSegment -> {
                    if (locked.any { it.startMs < s.endMs && it.endMs > s.startMs }) continue
                    // A stop inside a trip you joined is a pause, not a visit.
                    if (manualTrips.any { it.startMs <= s.startMs && it.endMs >= s.endMs }) continue
                    val place = matchOrCreate(s, places)
                    visits += VisitEntity(startMs = s.startMs, endMs = s.endMs, placeId = place.id)
                }
                is TripSegment -> {
                    // Trips you corrected are kept as they are.
                    if (manualTrips.any { it.startMs < s.endMs && it.endMs > s.startMs }) continue
                    // Only an activity change near this trip counts; an old "in vehicle" from hours ago doesn't.
                    val fromActivity = activities.lastOrNull { it.entering && it.timeMs in (s.startMs - 10 * 60_000)..(s.endMs) && it.type != "STILL" }
                    val mode = TravelModes.decide(fromActivity?.let { modeFor(it.type) }, s.distanceM, s.endMs - s.startMs, s.points)
                    trips += TripEntity(startMs = s.startMs, endMs = s.endMs, distanceM = s.distanceM, mode = mode.name)
                }
            }
        }
        val (mergedVisits, keptTrips) = joinWithinAreas(visits, trips, places)
        db.visits().insertAll(mergedVisits)
        db.trips().insertAll(keptTrips)
    }

    /**
     * Inside a drawn border (a campus, say), walking between buildings is still being there:
     * back-to-back visits to the same bordered place less than 45 min apart become one visit,
     * and the short trips between them are dropped.
     */
    private fun joinWithinAreas(visits: List<VisitEntity>, trips: List<TripEntity>, places: List<PlaceEntity>): Pair<List<VisitEntity>, List<TripEntity>> {
        val bordered = places.filter { it.area != null }.map { it.id }.toSet()
        if (bordered.isEmpty()) return visits to trips
        val out = mutableListOf<VisitEntity>()
        val dropped = mutableListOf<Pair<Long, Long>>()
        for (v in visits.sortedBy { it.startMs }) {
            val last = out.lastOrNull()
            if (last != null && last.placeId == v.placeId && v.placeId in bordered && v.startMs - last.endMs < 45 * 60_000L) {
                dropped += last.endMs to v.startMs
                out[out.size - 1] = last.copy(endMs = maxOf(last.endMs, v.endMs))
            } else out += v
        }
        val kept = trips.filter { t -> dropped.none { (a, b) -> t.startMs >= a - 60_000 && t.endMs <= b + 60_000 } }
        return out to kept
    }

    private suspend fun matchOrCreate(v: VisitSegment, places: MutableList<PlaceEntity>): PlaceEntity {
        val known = places.map { KnownPlace(it.id, it.name, it.lat, it.lon, it.radiusM, it.categoryId, Area.decode(it.area)) }
        PlaceMatcher.match(v.lat, v.lon, known)?.let { m -> return places.first { it.id == m.id } }
        val hour = Instant.ofEpochMilli(v.startMs).atZone(zone).hour
        val overnight = v.durationMs > 5 * 3_600_000L && hour >= 18
        val category = AutoCategorise.forNewPlace(null, listOf(hour), if (overnight) 3 else 0)
        val p = PlaceEntity(
            name = "Place near %.4f, %.4f".format(v.lat, v.lon),
            lat = v.lat, lon = v.lon,
            radiusM = v.radiusM.coerceIn(40.0, 150.0),
            categoryId = category,
        )
        val saved = p.copy(id = db.places().insert(p))
        places += saved
        return saved
    }

    /** Imports a Google Timeline file. Returns a short human summary. */
    suspend fun importGoogle(text: String): String {
        val r: ImportResult = GoogleTimelineImport.parse(text)
        if (r.isEmpty) return "Nothing recognised in that file."
        val places = db.places().allNow().toMutableList()
        val visits = r.visits.map { iv ->
            val existing = iv.googlePlaceId?.let { db.places().byGoogleId(it) }
                ?: places.firstOrNull { p -> PlaceMatcher.match(iv.lat, iv.lon, listOf(KnownPlace(p.id, p.name, p.lat, p.lon, p.radiusM, p.categoryId, Area.decode(p.area)))) != null }
            val place = existing ?: run {
                val p = PlaceEntity(
                    name = iv.name ?: "Place near %.4f, %.4f".format(iv.lat, iv.lon),
                    lat = iv.lat, lon = iv.lon, radiusM = 80.0,
                    categoryId = AutoCategorise.forNewPlace(iv.semanticType, emptyList(), 0),
                    googlePlaceId = iv.googlePlaceId,
                )
                p.copy(id = db.places().insert(p)).also { places += it }
            }
            VisitEntity(startMs = iv.startMs, endMs = iv.endMs, placeId = place.id, source = "import")
        }
        db.visits().insertAll(visits)
        db.trips().insertAll(r.trips.map { TripEntity(startMs = it.startMs, endMs = it.endMs, distanceM = it.distanceM, mode = it.mode.name, source = "import") })
        db.points().insertAll(r.points.map { PointEntity(timeMs = it.timeMs, lat = it.lat, lon = it.lon, accuracyM = it.accuracyM, speedMps = it.speedMps, source = "import") })
        // Raw-points-only files (old Records.json) need visit detection run over them.
        if (r.visits.isEmpty() && r.points.isNotEmpty()) {
            processImportedPoints(r.points)
        }
        return "Imported ${r.visits.size} visits, ${r.trips.size} trips and ${r.points.size} points (${r.format})."
    }

    private suspend fun processImportedPoints(points: List<GeoPoint>) {
        val places = db.places().allNow().toMutableList()
        val segs = detector.detect(points)
        db.visits().insertAll(segs.filterIsInstance<VisitSegment>().map { VisitEntity(startMs = it.startMs, endMs = it.endMs, placeId = matchOrCreate(it, places).id, source = "import") })
        db.trips().insertAll(segs.filterIsInstance<TripSegment>().map { TripEntity(startMs = it.startMs, endMs = it.endMs, distanceM = it.distanceM, mode = it.mode.name, source = "import") })
    }

    private fun modeFor(type: String) = when (type) {
        "WALKING", "ON_FOOT" -> TravelMode.WALKING
        "RUNNING" -> TravelMode.RUNNING
        "ON_BICYCLE" -> TravelMode.CYCLING
        "IN_VEHICLE" -> TravelMode.DRIVING
        else -> null
    }
}
