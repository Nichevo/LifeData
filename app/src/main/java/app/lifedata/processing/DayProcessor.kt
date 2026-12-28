package app.lifedata.processing

import androidx.room.withTransaction
import app.lifedata.core.Area
import app.lifedata.core.AutoCategorise
import app.lifedata.core.CategoryTree
import app.lifedata.core.ChangeWhat
import app.lifedata.core.Corrections
import app.lifedata.core.Covered
import app.lifedata.core.Gaps
import app.lifedata.core.Geo
import app.lifedata.core.GeoPoint
import app.lifedata.core.GoogleTimelineImport
import app.lifedata.core.Held
import app.lifedata.core.ImportResult
import app.lifedata.core.ImportedTrip
import app.lifedata.core.KnownPlace
import app.lifedata.core.Pauses
import app.lifedata.core.PlaceMatcher
import app.lifedata.core.RouteRules
import app.lifedata.core.Segment
import app.lifedata.core.Span
import app.lifedata.core.Spans
import app.lifedata.core.TripSegment
import app.lifedata.core.VisitDetector
import app.lifedata.core.VisitSegment
import app.lifedata.data.AppDatabase
import app.lifedata.data.Derived
import app.lifedata.data.PlaceEntity
import app.lifedata.data.PointEntity
import app.lifedata.data.TripEntity
import app.lifedata.data.TripParts
import app.lifedata.data.VisitEntity
import app.lifedata.data.VisitEntity.Companion.FIXED_END
import app.lifedata.data.VisitEntity.Companion.FIXED_START
import app.lifedata.data.dataLock
import app.lifedata.data.fits
import app.lifedata.data.noting
import app.lifedata.data.toCore
import app.lifedata.data.toVisit
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId

/**
 * Re-runs visit detection over recent raw points and rewrites the automatic visits and
 * trips for that window. Anything you corrected, noted or deleted is worked around.
 */
class DayProcessor(private val db: AppDatabase, private val zone: () -> ZoneId = ZoneId::systemDefault) {
    private val detector = VisitDetector()

    /**
     * Arriving, the 10-minute refresh, opening the app and a manual re-check can all ask for
     * processing at once. Run one at a time, or two runs each delete and re-add the same day
     * and leave every visit and trip twice.
     */
    suspend fun processWindow(fromMs: Long, toMs: Long) = dataLock.withLock { process(fromMs, toMs) }

    /** A re-check you asked for also brings back visits you deleted in that time. */
    suspend fun recheck(fromMs: Long, toMs: Long) = dataLock.withLock {
        db.removed().forgetSpans(fromMs, toMs)
        process(fromMs, toMs)
    }

    /**
     * Drops your changes to a trip and detects it again from its points. Returns false, leaving
     * the trip alone, when the points are no longer kept: there'd be nothing to rebuild it from.
     */
    suspend fun undoTrip(trip: TripEntity): Boolean = dataLock.withLock {
        val t = db.trips().byIdNow(trip.id) ?: return@withLock false
        val points = db.points().between(t.startMs, t.endMs + 1)
        val slack = 15 * 60_000L
        if (points.size < 2 || points.first().timeMs > t.startMs + slack || points.last().timeMs < t.endMs - slack) return@withLock false
        db.withTransaction { db.noting(ChangeWhat.RESET_TRIP) { noting ->
            noting.about = t.id
            db.trips().delete(t.id)
            // Stops you'd corrected or written about before joining over them come back as they were.
            Pauses.decode(t.pauses).map { it.toVisit() }.forEach { stop ->
                val parts = Spans.subtract(stop.span, db.visits().betweenNow(stop.startMs, stop.endMs).filter { it.isKept }.map { it.span })
                db.visits().insertAll(parts.mapIndexed { i, p -> stop.copy(startMs = p.startMs, endMs = p.endMs, note = stop.note.takeIf { i == 0 }) })
            }
            process(t.startMs - 3_600_000L, t.endMs + 3_600_000L)
        } }
        true
    }

    private suspend fun process(fromMs: Long, toMs: Long) = db.withTransaction {
        detectAgain(fromMs, toMs)
        removeDuplicates(fromMs - 2 * 86_400_000L, toMs)
    }

    /** Clears copies left by overlapping runs in earlier builds: same times and place, keep one. */
    private suspend fun removeDuplicates(fromMs: Long, toMs: Long) {
        db.visits().betweenNow(fromMs, toMs).groupBy { Triple(it.startMs, it.endMs, it.placeId) }.values
            .filter { it.size > 1 }.forEach { copies ->
                val keep = copies.firstOrNull { it.note != null } ?: copies.firstOrNull { it.locked || it.categoryOverrideId != null } ?: copies.minBy { it.id }
                copies.filter { it.id != keep.id }.forEach { db.visits().delete(it.id) }
            }
        db.trips().betweenNow(fromMs, toMs).groupBy { Triple(it.startMs, it.endMs, it.externalId) }.values
            .filter { it.size > 1 }.forEach { copies ->
                val keep = copies.firstOrNull { it.source != "auto" } ?: copies.minBy { it.id }
                copies.filter { it.id != keep.id }.forEach { db.trips().delete(it.id) }
            }
    }

    private suspend fun detectAgain(fromMs: Long, toMs: Long) {
        val now = System.currentTimeMillis()
        // Start a little earlier, and reach back to the start of the last stay before that, so a
        // long stay is re-detected whole instead of being cut in two (e.g. arriving home last
        // evening when the phone then went quiet overnight).
        val edge = fromMs - PAD_MS
        var lastStay = db.visits().betweenNow(edge - DAY_MS, edge + 1).maxByOrNull { it.endMs }?.startMs ?: edge
        // A stay you split or added a visit to is in several pieces: go back to where it began.
        while (lastStay > edge - 14 * DAY_MS) {
            val from = lastStay - 60_000L; val to = lastStay + 60_000L
            val earlier = (db.visits().betweenNow(from, to).map { it.startMs } + db.removed().spansBetween(from, to).map { it.startMs }).minOrNull() ?: break
            if (earlier >= lastStay) break
            lastStay = earlier
        }
        val tripAcross = db.trips().betweenNow(edge, edge + 1).minOfOrNull { it.startMs } ?: edge
        // When re-checking the past, stop at the end of whatever was going on at toMs, and look a
        // day further so that stay is seen whole. Everything after it stays as it is.
        val past = toMs < now - 60_000L
        val cutoff = if (!past) Long.MAX_VALUE else maxOf(toMs,
            db.visits().betweenNow(toMs - 1, toMs + 1).filter { !it.isKept }.maxOfOrNull { it.endMs } ?: toMs,
            db.trips().betweenNow(toMs - 1, toMs + 1).filter { it.source == "auto" }.maxOfOrNull { it.endMs } ?: toMs)
        val readTo = if (past) minOf(cutoff + DAY_MS, now) else toMs
        val raw = db.points().between(minOf(lastStay, tripAcross, edge), readTo)
        val (paused, outages) = db.outages().between(raw.firstOrNull()?.timeMs ?: return, readTo).partition { it.paused }
            .let { (p, o) -> p.map { Span(it.startMs, it.endMs) } to o.map { Span(it.startMs, it.endMs) } }
        val places = db.places().allNow().toMutableList()
        val known = places.map { it.known() }
        val segments = Gaps.split(raw.map { it.toGeo() }, outages, paused)
            .flatMap { part -> detector.detect(part) { lat, lon -> PlaceMatcher.match(lat, lon, known) != null } }.filter { it.startMs < cutoff }
        val firstStart = segments.firstOrNull()?.startMs ?: return
        val until = maxOf(readTo, segments.maxOf { it.endMs })

        val visitsThen = db.visits().betweenNow(firstStart, until)
        val tripsThen = db.trips().betweenNow(firstStart, until)
        val removed = db.removed().spansBetween(firstStart, until)
        // An automatic trip that began before the first point we have can't be rebuilt, so it stays.
        fun stays(t: TripEntity) = t.source != "auto" || t.startMs >= cutoff || t.startMs < firstStart - 60_000L
        val (keptTrips, oldTrips) = tripsThen.partition(::stays)
        val (keptVisits, oldVisits) = visitsThen.partition { it.isKept || it.startMs >= cutoff }

        // What detection has to work around.
        val fixed = keptTrips.map { Held(0, Span(it.startMs, it.endMs), startOpen = false, endOpen = false) } +
            keptVisits.filter { !it.isKept }.map { Held(0, it.span, startOpen = false, endOpen = false) }
        val yours = keptVisits.filter { it.isKept }.map { Held(it.id, it.span, it.fixed and FIXED_START == 0, it.fixed and FIXED_END == 0) }
        val gone = removed.map { Held(-it.id, Span(it.startMs, it.endMs), it.fixed and FIXED_START == 0, it.fixed and FIXED_END == 0) }

        val (stays, walks) = joinWithinAreas(segments, places, (fixed + yours + gone).map { it.span } + paused)
        val held = Corrections.follow(fixed + yours + gone, stays.map { Span(it.startMs, it.endMs) })

        oldVisits.forEach { db.visits().delete(it.id) }
        oldTrips.forEach { db.trips().delete(it.id) }
        for (h in held) {
            keptVisits.firstOrNull { it.isKept && it.id == h.id }?.let { v -> if (v.span != h.span) db.visits().update(v.copy(startMs = h.span.startMs, endMs = h.span.endMs)) }
            removed.firstOrNull { -it.id == h.id }?.let { r -> if (Span(r.startMs, r.endMs) != h.span) db.removed().update(r.copy(startMs = h.span.startMs, endMs = h.span.endMs)) }
        }

        val taken = held.map { it.span }
        val visits = stays.flatMap { s ->
            Spans.subtract(Span(s.startMs, s.endMs), taken).map { VisitEntity(startMs = it.startMs, endMs = it.endMs, placeId = matchOrCreate(s, places).id) }
        }.toMutableList()
        // Where the points for the start of an earlier visit are gone, keep what was known.
        oldVisits.filter { it.startMs < firstStart - 60_000L }.forEach { old ->
            val i = visits.indexOfFirst { it.placeId == old.placeId && it.startMs <= firstStart + 60_000L }
            if (i >= 0) visits[i] = visits[i].copy(startMs = old.startMs) else visits += old.copy(id = 0, endMs = firstStart)
        }

        val activities = db.activities().between(firstStart - PAD_MS, until)
        // Trips already kept, and visits you set, have that time: only what's left of a journey is new.
        val spokenFor = held.filter { it.id >= 0 }.map { it.span }
        val cleared = Covered(gone.filter { !it.startOpen && !it.endOpen }.map { it.span })
        val corrected = keptTrips.filter { it.source == "manual" }.associateByTo(LinkedHashMap()) { it.id }
        val trips = mutableListOf<TripEntity>()
        for (t in walks) {
            val legs = TripParts.legs(Span(t.startMs, t.endMs), t.distanceM, t.points, activities)
            /** The leg a trip you corrected is about: the one it mostly lies in. */
            fun legOf(y: TripEntity) = legs.maxByOrNull { minOf(it.span.endMs, y.endMs) - maxOf(it.span.startMs, y.startMs) }
            for (leg in legs) for (part in Spans.subtract(leg.span, spokenFor, minMs = 1)) {
                if (cleared.coveredMs(part) * 2 > part.ms) continue
                val all = part == leg.span
                val distanceM = if (all) leg.distanceM else Geo.pathLengthM(t.points, part)
                // The rest of a trip you corrected or confirmed while you were still on it belongs to it.
                val yours = corrected.values.firstOrNull { it.span.overlaps(leg.span) && (it.endMs == part.startMs || it.startMs == part.endMs) && legOf(it) === leg }
                if (yours != null) {
                    corrected[yours.id] = yours.copy(startMs = minOf(yours.startMs, part.startMs), endMs = maxOf(yours.endMs, part.endMs), distanceM = yours.distanceM + distanceM)
                    continue
                }
                if (!all && !TripParts.worthKeeping(part, distanceM)) continue
                val mode = if (all) leg.mode else TripParts.modeOf(part, distanceM, t.points.filter { it.timeMs in part.startMs..part.endMs }, activities)
                trips += TripEntity(startMs = part.startMs, endMs = part.endMs, distanceM = distanceM, mode = mode.name)
            }
        }
        keptTrips.forEach { t -> corrected[t.id]?.let { if (it != t) db.trips().update(it) } }
        db.visits().insertAll(visits)
        db.trips().insertAll(trips)
        followRouteRules(firstStart, until)
    }

    /**
     * Gives trips just detected the type you've said that route always has. Only once you've arrived,
     * because until then nobody knows which route it is.
     */
    private suspend fun followRouteRules(fromMs: Long, toMs: Long) {
        val rules = db.routeRules().allNow().ifEmpty { return }
        val from = fromMs - DAY_MS; val to = toMs + DAY_MS
        val byId = db.trips().betweenNow(from, to).associateBy { it.id }
        Derived.journeys(db.visits().betweenNow(from, to), byId.values.toList(), db.places().allNow(), db.journeyMarks().allNow()).forEach { j ->
            val rule = rules.lastOrNull { r -> r.toCore()?.covers(j.fromId, j.toId) == true }?.toCore() ?: return@forEach
            val t = byId[RouteRules.mainLeg(j).tripId]?.takeIf { it.source == "auto" && it.mode != rule.mode.name && it.endMs > fromMs } ?: return@forEach
            if (db.fits(t, rule.mode)) db.trips().update(t.copy(mode = rule.mode.name))
        }
    }

    /**
     * Inside a drawn border (a campus, say), walking between buildings is still being there:
     * back-to-back stays in the same bordered place less than 45 min apart become one, and the
     * short trips between them are dropped. Going out and coming back is a real trip, and so is
     * anything you corrected in between.
     */
    private fun joinWithinAreas(segments: List<Segment>, places: List<PlaceEntity>, held: List<Span>): Pair<List<VisitSegment>, List<TripSegment>> {
        val stays = segments.filterIsInstance<VisitSegment>()
        val trips = segments.filterIsInstance<TripSegment>()
        val areas = places.filter { it.area != null }.associate { it.id to Area.decode(it.area) }
        if (areas.isEmpty()) return stays to trips
        val out = mutableListOf<VisitSegment>()
        val dropped = mutableListOf<Span>()
        var lastPlace: Long? = null
        for (v in stays) {
            val last = out.lastOrNull()
            val place = match(v, places)?.id
            val area = areas[place]
            if (last != null && area != null && place == lastPlace && v.startMs - last.endMs < JOIN_GAP_MS) {
                val gap = Span(last.endMs, v.startMs)
                val between = trips.filter { it.startMs >= gap.startMs - 60_000 && it.endMs <= gap.endMs + 60_000 }
                val yoursBetween = held.any { minOf(it.endMs, gap.endMs) - maxOf(it.startMs, gap.startMs) > 2 * 60_000L }
                if (!yoursBetween && !Area.leaves(area, between.flatMap { it.points })) {
                    dropped += gap
                    out[out.size - 1] = last.copy(endMs = maxOf(last.endMs, v.endMs))
                    continue
                }
            }
            out += v
            lastPlace = place
        }
        return out to trips.filter { t -> dropped.none { t.startMs >= it.startMs - 60_000 && t.endMs <= it.endMs + 60_000 } }
    }

    private fun match(v: VisitSegment, places: List<PlaceEntity>): PlaceEntity? = match(v.lat, v.lon, places)

    private fun match(lat: Double, lon: Double, places: List<PlaceEntity>): PlaceEntity? =
        PlaceMatcher.match(lat, lon, places.map { it.known() })
            ?.let { m -> places.first { it.id == m.id } }

    private fun PlaceEntity.known() = KnownPlace(id, name, lat, lon, radiusM, categoryId, Area.decode(area))

    /** Unless you've deleted that group. */
    private suspend fun existing(categoryId: Long) = db.categories().byIdNow(categoryId)?.id ?: CategoryTree.OTHER_ID

    private suspend fun matchOrCreate(v: VisitSegment, places: MutableList<PlaceEntity>): PlaceEntity {
        match(v, places)?.let { return it }
        val hour = Instant.ofEpochMilli(v.startMs).atZone(zone()).hour
        // Only the first place you sleep is taken as home; later nights away are just nights away.
        val overnight = v.durationMs > 5 * 3_600_000L && hour >= 18 && places.none { it.categoryId == CategoryTree.HOME_ID }
        val category = existing(AutoCategorise.forNewPlace(null, listOf(hour), if (overnight) 3 else 0))
        val p = PlaceEntity(
            name = "Place near %.4f, %.4f".format(v.lat, v.lon),
            lat = v.lat, lon = v.lon,
            radiusM = v.radiusM.coerceIn(40.0, 150.0),
            categoryId = category,
        )
        return p.copy(id = db.places().insert(p)).also { places += it }
    }

    /**
     * Imports a Google Timeline file, filling in only what isn't recorded already, so importing
     * the same file twice changes nothing. Returns a short human summary.
     */
    suspend fun importGoogle(text: String): String {
        val r: ImportResult = GoogleTimelineImport.parse(text)
        if (r.isEmpty) return "Nothing recognised in that file."
        return dataLock.withLock { db.withTransaction { import(r) } }
    }

    private suspend fun import(r: ImportResult): String {
        val places = db.places().allNow().toMutableList()
        val recorded = db.visits().allNow().map { it.span } + db.trips().allNow().map { Span(it.startMs, it.endMs) }
        val before = Covered(recorded)
        val covered = Covered(recorded)
        val visits = mutableListOf<VisitEntity>()
        val trips = mutableListOf<TripEntity>()
        var known = 0

        suspend fun addVisit(span: Span, place: suspend () -> PlaceEntity) {
            val free = covered.free(span)
            if (span.ms <= 0 || free.isEmpty()) { known++; return }
            val id = place().id
            free.forEach { visits += VisitEntity(startMs = it.startMs, endMs = it.endMs, placeId = id, source = "import", fixed = VisitEntity.FIXED_BOTH) }
            covered.add(span)
        }
        fun addTrip(t: ImportedTrip) {
            val span = Span(t.startMs, t.endMs)
            if (span.ms <= 0 || before.coveredMs(span) * 2 > span.ms || trips.any { it.startMs == t.startMs && it.endMs == t.endMs }) { known++; return }
            trips += TripEntity(startMs = t.startMs, endMs = t.endMs, distanceM = t.distanceM, mode = t.mode.name, source = "import")
        }

        for (iv in r.visits.sortedBy { it.startMs }) addVisit(Span(iv.startMs, iv.endMs)) {
            iv.googlePlaceId?.let { g -> places.firstOrNull { it.googlePlaceId == g } } ?: match(iv.lat, iv.lon, places) ?: run {
                val p = PlaceEntity(
                    name = iv.name ?: "Place near %.4f, %.4f".format(iv.lat, iv.lon),
                    lat = iv.lat, lon = iv.lon, radiusM = 80.0,
                    categoryId = existing(AutoCategorise.forNewPlace(iv.semanticType, emptyList(), 0)),
                    googlePlaceId = iv.googlePlaceId,
                )
                p.copy(id = db.places().insert(p)).also { places += it }
            }
        }
        r.trips.forEach(::addTrip)
        // Raw-points-only files (old Records.json) need visit detection run over them.
        if (r.visits.isEmpty() && r.points.isNotEmpty()) for (s in detector.detect(r.points)) when (s) {
            is VisitSegment -> addVisit(Span(s.startMs, s.endMs)) { matchOrCreate(s, places) }
            is TripSegment -> addTrip(ImportedTrip(s.startMs, s.endMs, s.distanceM, s.mode))
        }
        db.visits().insertAll(visits)
        db.trips().insertAll(trips)

        // A month at a time, so years of points don't have to fit in memory twice.
        var points = 0
        r.points.groupBy { it.timeMs / (30 * DAY_MS) }.values.forEach { chunk ->
            val have = db.points().between(chunk.minOf { it.timeMs }, chunk.maxOf { it.timeMs } + 1).mapTo(HashSet()) { it.timeMs }
            val new = chunk.filter { have.add(it.timeMs) }
            points += new.size
            db.points().insertAll(new.map { PointEntity(timeMs = it.timeMs, lat = it.lat, lon = it.lon, accuracyM = it.accuracyM, speedMps = it.speedMps, source = "import") })
        }
        // Copies left by importing the same file twice in earlier builds.
        removeDuplicates(0, Long.MAX_VALUE)
        return "Imported ${visits.size} visits, ${trips.size} trips and $points points (${r.format})." +
            if (known > 0) " $known were already recorded, so they were left as they are." else ""
    }

    private fun PointEntity.toGeo() = GeoPoint(timeMs, lat, lon, accuracyM, speedMps)

    companion object {
        private const val DAY_MS = 86_400_000L
        private const val PAD_MS = 6 * 3_600_000L
        /** A stop up to this long can be a pause: the most a trip can be joined across. */
        const val JOIN_GAP_MS = 45 * 60_000L
    }
}
