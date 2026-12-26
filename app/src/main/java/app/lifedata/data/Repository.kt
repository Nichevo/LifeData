package app.lifedata.data

import androidx.room.withTransaction
import app.lifedata.core.Area
import app.lifedata.core.CategoryNode
import app.lifedata.core.ChangeWhat
import app.lifedata.core.CategoryTree
import app.lifedata.core.Covered
import app.lifedata.core.ExportRow
import app.lifedata.core.DayRecorded
import app.lifedata.core.Exporters
import app.lifedata.core.Gaps
import app.lifedata.core.Geo
import app.lifedata.core.GeoPoint
import app.lifedata.core.Journeys
import app.lifedata.core.Pause
import app.lifedata.core.LocalDays
import app.lifedata.core.Pauses
import app.lifedata.core.Recorded
import app.lifedata.core.TimeEntry
import app.lifedata.core.TravelMode
import app.lifedata.core.Goal
import app.lifedata.core.GoalKind
import app.lifedata.core.Span
import app.lifedata.core.TagIds
import app.lifedata.core.Spans
import app.lifedata.core.TripAway
import app.lifedata.core.TripInfo
import app.lifedata.processing.DayProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock

/**
 * Time with nothing recorded, and the visits either side of it that could be stretched to fill it.
 * [removed] means you deleted what was there and [paused] that you'd paused recording, so neither is
 * the recorder's doing.
 */
data class Gap(val span: Span, val before: VisitEntity?, val after: VisitEntity?, val removed: Boolean, val paused: Boolean = false) {
    /** Time that should have been recorded and wasn't. */
    val missed: Boolean get() = !removed && !paused
}

class Repository(val db: AppDatabase) {

    val tree: Flow<CategoryTree> = db.categories().all().map { list ->
        CategoryTree(list.map { CategoryNode(it.id, it.name, it.parentId, it.colorArgb) })
    }

    val places: Flow<List<PlaceEntity>> = db.places().all()

    /** Everything as category-tagged time, the input for every summary screen. */
    val timeEntries: Flow<List<TimeEntry>> = combine(db.visits().all(), db.trips().all(), places) { v, t, p -> TimeSpent.entries(v, t, p) }

    val trips: Flow<List<TripInfo>> = db.trips().all().map { TimeSpent.trips(it) }

    val goals: Flow<List<Goal>> = db.goals().all().map { list -> list.map { it.toGoal() } }

    suspend fun addGoal(g: Goal) = db.goals().insert(
        GoalEntity(kind = g.kind.name, target = g.target, categoryId = g.categoryId, mode = g.mode?.name, atMost = g.atMost)
    )

    suspend fun deleteGoal(id: Long) = db.goals().delete(id)

    suspend fun seedIfEmpty() {
        if (db.categories().count() == 0) {
            db.categories().insertAll(CategoryTree.DEFAULTS.map { CategoryEntity(it.id, it.name, it.parentId, it.colorArgb) })
        }
    }

    // ---- Gaps ---------------------------------------------------------------------------------

    /**
     * The gaps that touch [fromMs] to [toMs], each whole even where it runs past midnight. Time
     * since the last thing recorded only counts when [stopped] says recording isn't going on:
     * otherwise you're simply still moving.
     */
    suspend fun gaps(fromMs: Long, toMs: Long, stopped: Boolean, now: Long = System.currentTimeMillis()): List<Gap> {
        val to = minOf(toMs, now)
        if (to <= fromMs) return emptyList()
        val first = listOfNotNull(db.visits().nextStart(0), db.trips().nextStart(0)).minOrNull() ?: return emptyList()
        val recorded = db.visits().betweenNow(fromMs, to).map { it.span } + db.trips().betweenNow(fromMs, to).map { Span(it.startMs, it.endMs) }
        return Gaps.of(recorded, fromMs, to, first).flatMap { hole ->
            val start = if (hole.startMs > fromMs) hole.startMs
                else listOfNotNull(db.visits().previousEnd(fromMs), db.trips().previousEnd(fromMs)).maxOrNull() ?: hole.startMs
            val end = if (hole.endMs < to) hole.endMs
                else listOfNotNull(db.visits().nextStart(to), db.trips().nextStart(to)).minOrNull() ?: if (stopped) now else return@flatMap emptyList()
            val paused = db.outages().between(start, end).filter { it.paused }.map { Span(it.startMs, it.endMs) }
            Gaps.byPause(Span(start, end), paused).filter { it.first.endMs > fromMs && it.first.startMs < to }.map { (span, byYou) -> gap(span, byYou) }
        }
    }

    private suspend fun gap(span: Span, paused: Boolean): Gap {
        val (start, end) = span
        val gone = db.removed().spansBetween(start, end).sumOf { minOf(it.endMs, end) - maxOf(it.startMs, start) }
        return Gap(span,
            before = db.visits().betweenNow(start - 1, start + 1).firstOrNull { it.endMs == start },
            after = db.visits().betweenNow(end - 1, end + 1).firstOrNull { it.startMs == end },
            removed = gone * 2 > span.ms, paused = paused)
    }

    /** You were still at the place before the gap, or already at the one after it. */
    suspend fun fillGap(gap: Gap, stretch: VisitEntity) =
        if (stretch.id == gap.before?.id) setVisitTimes(stretch, stretch.startMs, gap.span.endMs) else setVisitTimes(stretch, gap.span.startMs, stretch.endMs)

    /** How recording has gone lately, for the recording health page. */
    data class Health(
        val days: List<DayRecorded>, /** Time with GPS on, for each of [days]. */ val gpsMs: List<Long>,
        /** Before this, GPS time is worked out from the fixes, because it wasn't noted yet. Null if it all was. */ val gpsEstimatedUntil: Long?,
        /** Whether the recorder or Location was off for most of what the worst day missed. */ val worstWasOff: Boolean,
    ) {
        val worst: DayRecorded? get() = days.maxByOrNull { it.missedMs }?.takeIf { it.missedMs > 0 }
        val missedMs: Long get() = days.sumOf { it.missedMs }
        val fraction: Double get() = 1 - missedMs.toDouble() / days.sumOf { it.wholeMs }.coerceAtLeast(1)
    }

    /** The last [count] days. [gpsSince] is when GPS last went on, if it still is. Null before anything is recorded. */
    suspend fun health(days: LocalDays, stopped: Boolean, gpsSince: Long?, count: Int = 28, now: Long = System.currentTimeMillis()): Health? {
        val first = listOfNotNull(db.visits().nextStart(0), db.trips().nextStart(0)).minOrNull() ?: return null
        val from = days.startOf(days.date(now).minusDays(count - 1L))
        val missed = gaps(from, now, stopped, now).filter { it.missed }.map { it.span }
        val list = Recorded.byDay(missed, days, count, first, now)
        val noted = db.gpsOn().firstMs() ?: gpsSince ?: now
        val gps = Recorded.gpsFrom(db.points().phoneTimes(from, noted)) + db.gpsOn().since(from).map { Span(it.startMs, it.endMs) } + listOfNotNull(gpsSince?.let { Span(it, now) })
        val h = Health(list, Recorded.perDay(gps, days, list.map { it.date }), noted.takeIf { days.startOf(days.date(it)) > maxOf(from, first) }, false)
        val worst = h.worst ?: return h
        val day = Span(days.startOf(worst.date), days.startOf(worst.date.plusDays(1)))
        val off = Covered(db.outages().between(day.startMs, day.endMs).filter { !it.paused }.map { Span(it.startMs, it.endMs) })
        return h.copy(worstWasOff = missed.filter { it.overlaps(day) }.sumOf { off.coveredMs(Span(maxOf(it.startMs, day.startMs), minOf(it.endMs, day.endMs))) } * 2 >= worst.missedMs)
    }

    // ---- Needs a look ---------------------------------------------------------------------------

    /** A place's name is right as it is, so it isn't brought up again. */
    suspend fun nameIsFine(placeId: Long) = edit { db.places().byIdNow(placeId)?.let { db.places().update(it.copy(nameOk = true)) } }

    /** A trip's type is right as it is, so it's kept and not asked about again. */
    suspend fun confirmTrip(trip: TripEntity) = setTripMode(trip, runCatching { TravelMode.valueOf(trip.mode) }.getOrDefault(TravelMode.UNKNOWN))

    // ---- Corrections ------------------------------------------------------------------------
    //
    // Detection replaces automatic rows as it runs, and the visit you're in is drawn longer than
    // it is saved. So every correction starts from the saved row, not from the copy on screen.

    internal suspend fun <T> edit(block: suspend () -> T): T = dataLock.withLock { db.withTransaction { block() } }

    /** As [edit], and kept for 30 days in Recently changed, from where it can be undone. */
    internal suspend fun <T> noted(what: ChangeWhat, day: Span? = null, block: suspend (Noting) -> T): T = edit { db.noting(what, day, block) }

    private fun overlapMs(aStart: Long, aEnd: Long, bStart: Long, bEnd: Long) = minOf(aEnd, bEnd) - maxOf(aStart, bStart)

    internal suspend fun saved(v: VisitEntity): VisitEntity? = db.visits().byIdNow(v.id)
        ?: db.visits().betweenNow(v.startMs, v.endMs)
            .filter { overlapMs(it.startMs, it.endMs, v.startMs, v.endMs) * 2 >= minOf(it.endMs - it.startMs, v.endMs - v.startMs) }
            .maxWithOrNull(compareBy<VisitEntity> { it.placeId == v.placeId }.thenBy { overlapMs(it.startMs, it.endMs, v.startMs, v.endMs) })

    internal suspend fun saved(t: TripEntity): TripEntity? = db.trips().byIdNow(t.id)
        ?: db.trips().betweenNow(t.startMs, t.endMs).maxByOrNull { overlapMs(it.startMs, it.endMs, t.startMs, t.endMs) }

    private suspend fun editVisit(visit: VisitEntity, what: ChangeWhat, change: (VisitEntity) -> VisitEntity) =
        noted(what) { noting -> saved(visit)?.let { noting.about = it.id; db.visits().update(change(it)) } }

    private suspend fun editPlace(id: Long, what: ChangeWhat, change: (PlaceEntity) -> PlaceEntity) =
        noted(what) { noting -> db.places().byIdNow(id)?.let { noting.about = id; db.places().update(change(it)) } }

    suspend fun reclassifyVisit(visit: VisitEntity, categoryId: Long) = editVisit(visit, ChangeWhat.VISIT_GROUP) { it.copy(categoryOverrideId = categoryId, locked = true) }

    /**
     * Deletes a visit for good: the time is remembered, or the next detection would put it back.
     * A visit you added yourself just goes, and whatever was detected there can return.
     */
    suspend fun deleteVisit(visit: VisitEntity) = noted(ChangeWhat.DELETED_VISIT) { noting ->
        val v = saved(visit) ?: return@noted
        noting.about = v.id
        db.visits().delete(v.id)
        if (v.source != "manual") db.removed().insertAll(listOf(RemovedEntity(startMs = v.startMs, endMs = v.endMs, fixed = v.fixed)))
    }

    suspend fun setPlaceCategory(place: PlaceEntity, categoryId: Long) = editPlace(place.id, ChangeWhat.PLACE_GROUP) { it.copy(categoryId = categoryId, categoryUserSet = true) }

    suspend fun setPlacePrivate(place: PlaceEntity, private: Boolean) = editPlace(place.id, ChangeWhat.PLACE_PRIVATE) { it.copy(isPrivate = private) }

    /** Renaming a place "Home" or "Work" also files it there, unless you've picked a category yourself. */
    suspend fun renamePlace(place: PlaceEntity, name: String) {
        val cat = when (name.lowercase()) { "home" -> CategoryTree.HOME_ID; "work" -> 2L; else -> null }
        editPlace(place.id, ChangeWhat.PLACE_NAME) { if (cat != null && !it.categoryUserSet) it.copy(name = name, categoryId = cat) else it.copy(name = name) }
    }

    /**
     * Fills in what the map says about a place. Anything you changed while the lookup was running
     * is kept: a name you gave it, or a category you picked.
     */
    suspend fun fillPlace(id: Long, name: String?, categoryPath: List<String>?, osmType: String?, city: String?, country: String?) = edit {
        val p = db.places().byIdNow(id) ?: return@edit
        val open = !p.categoryUserSet && (p.categoryId == null || p.categoryId == CategoryTree.OTHER_ID)
        db.places().update(p.copy(
            name = if (name != null && p.name.startsWith("Place near ")) name else p.name,
            categoryId = (if (open) categoryPath?.let { ensurePath(it) } else null) ?: p.categoryId,
            osmType = osmType ?: p.osmType,
            // Blank means "looked up, none found", so it isn't asked for again.
            city = city ?: p.city ?: osmType?.let { "" }, country = country ?: p.country ?: osmType?.let { "" },
        ))
    }

    /** One-off tidy: places already called Home/Work but still filed under Other. */
    suspend fun fixHomeWorkCategories() {
        db.places().allNow().filter { !it.categoryUserSet && (it.categoryId == null || it.categoryId == CategoryTree.OTHER_ID) }
            .forEach { p -> if (p.name.equals("home", true) || p.name.equals("work", true)) edit { db.places().update(p.copy(categoryId = if (p.name.equals("home", true)) CategoryTree.HOME_ID else CategoryTree.WORK_ID)) } }
    }

    /**
     * Saves (or clears, when [corners] is empty) the border around a place. Other places
     * inside the new border are folded into it, so every building on a campus becomes one place.
     * Returns how many places were folded in.
     */
    suspend fun setPlaceArea(place: PlaceEntity, corners: List<Pair<Double, Double>>): Int = noted(ChangeWhat.PLACE_BORDER) { noting ->
        val place = db.places().byIdNow(place.id) ?: return@noted 0
        noting.about = place.id
        if (corners.size < 3) { db.places().update(place.copy(area = null)); return@noted 0 }
        val keepPin = Area.contains(corners, place.lat, place.lon)
        val (lat, lon) = if (keepPin) place.lat to place.lon else Area.centre(corners)
        db.places().update(place.copy(area = Area.encode(corners), lat = lat, lon = lon))
        val others = db.places().allNow().filter { it.id != place.id && it.area == null && Area.contains(corners, it.lat, it.lon) }
        others.forEach { merge(it, place.id) }
        joinVisits(place.id, corners)
        others.size
    }

    /**
     * A suggested border from the last [days] days: fixes during visits to this place and to
     * places within 500 m of it (other buildings on the site), and on short walks between them.
     */
    suspend fun suggestBorder(place: PlaceEntity, days: Int = 60): List<Pair<Double, Double>>? {
        val since = System.currentTimeMillis() - days * 86_400_000L
        val nearIds = db.places().allNow().filter { Geo.distanceM(it.lat, it.lon, place.lat, place.lon) <= 500 }.map { it.id }.toSet() + place.id
        val stays = db.visits().allNow().filter { it.placeId in nearIds && it.endMs > since }.sortedBy { it.startMs }
        if (stays.isEmpty()) return null
        // Visits plus the gaps between back-to-back ones under 45 min (walking between buildings).
        val windows = stays.map { it.startMs to it.endMs } +
            stays.zipWithNext().filter { (a, b) -> b.startMs - a.endMs in 0..45 * 60_000L }.map { (a, b) -> a.endMs to b.startMs }
        val pts = windows.flatMap { (s, e) -> db.points().between(s, e + 1) }
            .filter { Geo.distanceM(it.lat, it.lon, place.lat, place.lon) <= 800 }
            .map { app.lifedata.core.TrackPoint(it.timeMs, it.lat, it.lon, it.accuracyM, it.speedMps, null) }
        return app.lifedata.core.BoundarySuggest.border(pts)
    }

    /** A suggested zone: where you sit still longest during visits here, leaving out walks. Returns corners and share of time. */
    suspend fun suggestZone(place: PlaceEntity, days: Int = 30): Pair<List<Pair<Double, Double>>, Double>? {
        val since = System.currentTimeMillis() - days * 86_400_000L
        val border = Area.decode(place.area)
        val still = db.visits().allNow().filter { it.placeId == place.id && it.endMs > since }.flatMap { v ->
            val end = minOf(v.endMs, System.currentTimeMillis())
            val pts = db.points().between(v.startMs, end + 1).map { app.lifedata.core.TrackPoint(it.timeMs, it.lat, it.lon, it.accuracyM, it.speedMps, null) }
            val walks = app.lifedata.core.SiteBreakdown.of(pts, v.startMs, end, emptyList()).walks
            pts.filter { p -> walks.none { p.timeMs in it.startMs..it.endMs } && (border == null || Area.contains(border, p.lat, p.lon)) }
        }
        return app.lifedata.core.BoundarySuggest.zone(still)
    }

    /** Adds, redraws or (with no corners) removes a named zone inside a place, e.g. "Desk". */
    suspend fun setPlaceZone(place: PlaceEntity, oldName: String?, name: String, corners: List<Pair<Double, Double>>) = noted(ChangeWhat.PLACE_ZONE) { noting ->
        val fresh = db.places().byIdNow(place.id) ?: return@noted
        noting.about = place.id
        val zones = app.lifedata.core.SiteBreakdown.decode(fresh.zones).filter { it.name != oldName && it.name != name }
        val next = if (corners.size >= 3) zones + app.lifedata.core.Zone(app.lifedata.core.SiteBreakdown.clean(name), corners) else zones
        db.places().update(fresh.copy(zones = app.lifedata.core.SiteBreakdown.encode(next).ifBlank { null }))
    }

    /**
     * Back-to-back visits to one place under 45 min apart become one, and the walks between are
     * dropped. Going out through the border and back is left alone, and so is anything else you
     * did in between.
     */
    private suspend fun joinVisits(placeId: Long, border: List<Pair<Double, Double>>) {
        val visits = db.visits().allNow().filter { it.placeId == placeId }.sortedBy { it.startMs }
        var cur: VisitEntity? = null
        for (v in visits) {
            val c = cur
            if (c != null && v.startMs - c.endMs in 0 until DayProcessor.JOIN_GAP_MS && c.categoryOverrideId == v.categoryOverrideId && nothingBetween(c, v, border)) {
                db.trips().deleteStartingBetween(c.endMs - 60_000, v.startMs)
                val joined = c.copy(
                    endMs = maxOf(c.endMs, v.endMs), note = joinNotes(c.note, v.note), tags = TagIds.join(c.tags, v.tags),
                    locked = c.locked || v.locked,
                    fixed = (c.fixed and VisitEntity.FIXED_START) or (v.fixed and VisitEntity.FIXED_END),
                )
                db.visits().update(joined); db.visits().delete(v.id)
                cur = joined
            } else cur = v
        }
    }

    private suspend fun nothingBetween(a: VisitEntity, b: VisitEntity, border: List<Pair<Double, Double>>): Boolean {
        if (db.visits().betweenNow(a.endMs, b.startMs).any { it.id != a.id && it.id != b.id }) return false
        if (db.trips().betweenNow(a.endMs, b.startMs).any { it.source != "auto" }) return false
        val points = db.points().between(a.endMs, b.startMs).map { GeoPoint(it.timeMs, it.lat, it.lon, it.accuracyM, it.speedMps) }
        return !Area.leaves(border, points)
    }

    /** You said how you really travelled; marked manual so re-processing keeps it. */
    suspend fun setTripMode(trip: TripEntity, mode: TravelMode) = noted(ChangeWhat.TRIP_TYPE) { noting ->
        val t = saved(trip) ?: return@noted
        // Saying it's right as it is isn't a change to undo.
        noting.about = t.id; noting.skip = t.mode == mode.name
        db.trips().update(t.copy(mode = mode.name, source = if (t.source == "mileagelog") t.source else "manual"))
    }

    /**
     * Makes [first] and [second] one trip: the stop between them becomes a pause. Visits in
     * the gap are removed (one with a note is kept with the trip), and the joined trip is marked
     * manual so re-processing keeps it.
     * Does nothing across a stop longer than [DayProcessor.JOIN_GAP_MS], which is a real visit.
     */
    suspend fun joinTrips(first: TripEntity, second: TripEntity) = noted(ChangeWhat.JOINED_TRIPS) { noting ->
        val x = saved(first); val y = saved(second)
        if (x == null || y == null || x.id == y.id) return@noted
        val (a, b) = if (x.startMs <= y.startMs) x to y else y to x
        noting.about = a.id
        if (b.startMs - a.endMs > DayProcessor.JOIN_GAP_MS) return@noted
        val stops = db.visits().betweenNow(a.endMs - 60_000, b.startMs + 60_000)
            .filter { it.startMs >= a.endMs - 60_000 && it.endMs <= b.startMs + 60_000 }
        stops.forEach { db.visits().delete(it.id) }
        // What you'd written or corrected there stays with the trip, and comes back if you undo this.
        val pauses = Pauses.decode(a.pauses) + stops.filter { it.isKept }.map { it.toPause() } + Pauses.decode(b.pauses)
        db.trips().betweenNow(a.endMs, b.startMs).filter { it.id != a.id && it.id != b.id && it.startMs >= a.endMs && it.endMs <= b.startMs }
            .forEach { db.trips().delete(it.id) }
        db.trips().delete(b.id)
        db.trips().update(a.copy(endMs = maxOf(a.endMs, b.endMs), distanceM = a.distanceM + b.distanceM, tags = TagIds.join(a.tags, b.tags), source = "manual", pauses = Pauses.encode(pauses)))
    }

    /**
     * Saves a trip from the mileage app, new or changed, with its [track]. For the time it covers it
     * replaces what the phone made out: other trips are cut back to the parts outside it, so the
     * walk to the car stays, and so are visits (brief "stops" at lights go). Visits you corrected stay.
     */
    suspend fun saveCarTrip(trip: TripEntity, track: List<PointEntity>) = edit {
        // Deleted while its file was being read.
        if (trip.externalId in db.removed().externalIds()) return@edit
        val old = db.trips().fromSource(TripEntity.MILEAGE).firstOrNull { it.externalId == trip.externalId }
        val others = db.trips().betweenNow(trip.startMs, trip.endMs).filter { it.source != TripEntity.MILEAGE }
        // Already corrected on the phone's version of the same journey, or on this one before.
        val corrected = others.firstOrNull { it.source == "manual" && overlapMs(it.startMs, it.endMs, trip.startMs, trip.endMs) * 5 >= maxOf(it.span.ms, trip.span.ms) * 4 }
        val row = trip.copy(id = old?.id ?: 0, tags = old?.tags ?: corrected?.tags, mode = old?.mode ?: corrected?.mode ?: trip.mode)
        if (old != null) {
            db.points().deleteSourceBetween(TripEntity.MILEAGE, old.startMs, old.endMs)
            db.trips().update(row)
        } else db.trips().insertAll(listOf(row))
        others.forEach { TripParts.cut(db, it, listOf(trip.span), dropCovered = true) }
        db.visits().betweenNow(trip.startMs, trip.endMs).filter { !it.isKept }.forEach { v ->
            val parts = Spans.subtract(v.span, listOf(trip.span))
            if (parts.isEmpty()) db.visits().delete(v.id)
            else {
                db.visits().update(v.copy(startMs = parts[0].startMs, endMs = parts[0].endMs))
                db.visits().insertAll(parts.drop(1).map { v.copy(id = 0, startMs = it.startMs, endMs = it.endMs) })
            }
        }
        db.points().insertAll(track)
    }

    /** One-off tidy: visits and trips that earlier builds let overlap a visit you'd corrected, which counted that time twice. */
    suspend fun mendOverlaps() = edit {
        val kept = db.visits().allNow().filter { it.isKept && it.endMs > it.startMs }
        var last: VisitEntity? = null
        for (v in kept) {
            val before = last
            if (before != null && v.endMs <= before.endMs && v.span != before.span) {
                // The later correction was put over this one: it goes around it, as it would now.
                val parts = Spans.subtract(before.span, listOf(v.span))
                if (parts.isEmpty()) continue
                val rows = parts.mapIndexed { i, p ->
                    before.copy(id = if (i == 0) before.id else 0, startMs = p.startMs, endMs = p.endMs, note = before.note.takeIf { i == 0 },
                        fixed = before.fixed or (if (p.startMs != before.startMs) VisitEntity.FIXED_START else 0) or (if (p.endMs != before.endMs) VisitEntity.FIXED_END else 0))
                }
                db.visits().update(rows.first()); db.visits().insertAll(rows.drop(1))
                // What's after it can still have another one inside.
                last = db.visits().betweenNow(v.endMs, before.endMs).firstOrNull { it.startMs == v.endMs && it.placeId == before.placeId }
            } else if (before == null || v.endMs > before.endMs) last = v
        }
        val taken = Covered(db.visits().allNow().filter { it.isKept }.map { it.span })
        db.trips().allNow().filter { it.source != TripEntity.MILEAGE && taken.coveredMs(it.span) > 0 }.forEach { t ->
            TripParts.cut(db, t, db.visits().betweenNow(t.startMs, t.endMs).filter { it.isKept }.map { it.span }, dropCovered = t.source == "auto")
        }
    }

    /** Merge [from] into [into]: all its visits move over and [from] is removed. */
    suspend fun mergePlaces(from: PlaceEntity, into: PlaceEntity) = noted(ChangeWhat.MERGED_PLACES) { noting -> noting.about = into.id; merge(from, into.id) }

    private suspend fun merge(from: PlaceEntity, intoId: Long) {
        val into = db.places().byIdNow(intoId) ?: return
        db.visits().movePlace(from.id, into.id)
        db.places().delete(from.id)
        movePlaceInRules(from.id, into.id)
        // A spot just next door (GPS drift at home, say) should match [into] from now on too,
        // so widen its catch area to reach it, within reason.
        val d = Geo.distanceM(from.lat, from.lon, into.lat, into.lon)
        if (into.area == null && d <= 250 && d + 25 > into.radiusM) db.places().update(into.copy(radiusM = d + 25))
    }

    /** Finds or creates a category path such as [Shopping, Supermarkets]; returns the last id. It stops short of a group you've deleted. */
    suspend fun ensurePath(names: List<String>): Long? {
        var parent: Long? = null
        for ((i, n) in names.withIndex()) {
            val found = db.categories().find(n, parent)
            if (found?.gone == true) return parent
            parent = found?.id ?: run {
                if (i == 0) return null // never invent new top-level categories
                val color = db.categories().allNow().first { it.id == parent }.colorArgb
                db.categories().insert(CategoryEntity(name = n, parentId = parent, colorArgb = color, autoName = n))
            }
        }
        return parent
    }

    suspend fun addManualVisit(placeId: Long, startMs: Long, endMs: Long) = noted(ChangeWhat.ADDED_VISIT) { noting ->
        if (endMs <= startMs) return@noted
        val room = db.makeRoom(Span(startMs, endMs))
        db.visits().insertAll(room.parts.mapIndexed { i, p ->
            VisitEntity(startMs = p.startMs, endMs = p.endMs, placeId = placeId, source = "manual", locked = true, note = room.note.takeIf { i == 0 }, fixed = VisitEntity.FIXED_BOTH)
        })
    }

    /**
     * New start/end times for one visit. Only a time you changed is held to what you set; the
     * other still follows what's detected, so fixing when you arrived doesn't end the visit you're in.
     */
    suspend fun setVisitTimes(visit: VisitEntity, startMs: Long, endMs: Long) = noted(ChangeWhat.VISIT_TIMES) { noting ->
        val v = saved(visit) ?: return@noted
        noting.about = v.id
        val newStart = startMs != visit.startMs; val newEnd = endMs != visit.endMs
        val span = Span(if (newStart) startMs else v.startMs, if (newEnd) endMs else v.endMs)
        if (!newStart && !newEnd || span.ms <= 0) return@noted
        val room = db.makeRoom(span, except = v.id, dropTrips = true)
        val rows = room.parts.mapIndexed { i, p ->
            v.copy(id = if (i == 0) v.id else 0, startMs = p.startMs, endMs = p.endMs, locked = true,
                note = if (i == 0) joinNotes(v.note, room.note) else null,
                fixed = v.fixed or (if (newStart || p.startMs != span.startMs) VisitEntity.FIXED_START else 0) or (if (newEnd || p.endMs != span.endMs) VisitEntity.FIXED_END else 0))
        }
        db.visits().update(rows.first())
        db.visits().insertAll(rows.drop(1))
        // You weren't here in the part you cut off, so detection mustn't put it back.
        db.removed().insertAll(listOfNotNull(
            RemovedEntity(startMs = v.startMs, endMs = minOf(span.startMs, v.endMs), fixed = VisitEntity.FIXED_END or (v.fixed and VisitEntity.FIXED_START)).takeIf { newStart },
            RemovedEntity(startMs = maxOf(span.endMs, v.startMs), endMs = maxOf(v.endMs, visit.endMs), fixed = VisitEntity.FIXED_START or (v.fixed and VisitEntity.FIXED_END)).takeIf { newEnd },
        ).filter { it.endMs > it.startMs })
    }

    /** Cuts one visit into two at [atMs]; both halves are kept, joined at the time you picked. */
    suspend fun splitVisit(visit: VisitEntity, atMs: Long) = noted(ChangeWhat.SPLIT_VISIT) { noting ->
        val v = saved(visit) ?: return@noted
        noting.about = v.id
        // The copy on screen may be drawn up to now, but never past whatever came next.
        val next = listOfNotNull(db.visits().nextStart(v.endMs), db.trips().nextStart(v.endMs)).minOrNull() ?: Long.MAX_VALUE
        val end = if (v.fixed and VisitEntity.FIXED_END != 0) v.endMs else maxOf(v.endMs, minOf(visit.endMs, next))
        if (atMs <= v.startMs || atMs >= end) return@noted
        db.visits().update(v.copy(endMs = atMs, locked = true, fixed = v.fixed or VisitEntity.FIXED_END))
        db.visits().insertAll(listOf(v.copy(id = 0, startMs = atMs, endMs = end, note = null, locked = true, fixed = v.fixed or VisitEntity.FIXED_START)))
    }

    /** Says this visit was really at another place (only this visit, not the whole place). */
    suspend fun changeVisitPlace(visit: VisitEntity, placeId: Long) = editVisit(visit, ChangeWhat.MOVED_VISIT) { it.copy(placeId = placeId, categoryOverrideId = null, locked = true) }

    /** A brand new place from a point on the map, so a missed visit can be added there. */
    suspend fun addPlace(name: String, lat: Double, lon: Double, categoryId: Long?): Long =
        db.places().insert(PlaceEntity(name = name, lat = lat, lon = lon, radiusM = 75.0, categoryId = categoryId, categoryUserSet = categoryId != null))

    suspend fun setNote(visit: VisitEntity, note: String?) = editVisit(visit, ChangeWhat.NOTE) { it.copy(note = note?.trim()?.ifBlank { null }) }

    // ---- Journeys -------------------------------------------------------------------------------

    /**
     * One-off tidy: trips from before LifeData could tell a walk to the car from the drive after it.
     * Only ones you haven't touched, and only where the points and activity changes are still kept.
     */
    suspend fun cutIntoLegs() {
        for (id in db.trips().fromSource("auto").map { it.id }) edit {
            val t = db.trips().byIdNow(id)?.takeIf { it.source == "auto" } ?: return@edit
            val points = db.points().between(t.startMs, t.endMs + 1).filter { it.source != TripEntity.MILEAGE && it.accuracyM <= 150f }
                .map { GeoPoint(it.timeMs, it.lat, it.lon, it.accuracyM, it.speedMps) }
            val legs = TripParts.legs(t.span, t.distanceM, points, db.activities().between(t.startMs - 10 * 60_000L, t.endMs))
            if (legs.size < 2) return@edit
            val rows = legs.map { t.copy(id = 0, startMs = it.span.startMs, endMs = it.span.endMs, distanceM = it.distanceM, mode = it.mode.name) }
            db.trips().update(rows.first().copy(id = t.id))
            db.trips().insertAll(rows.drop(1))
        }
    }

    /** You said the time [between] two trips is part of one journey, or that it ends it. */
    suspend fun markJourney(between: Span, together: Boolean) = noted(ChangeWhat.JOURNEY) { noting ->
        db.journeyMarks().allNow().filter { Journeys.about(Span(it.startMs, it.endMs), between) }.forEach { db.journeyMarks().delete(it.id) }
        db.journeyMarks().insert(JourneyMarkEntity(startMs = between.startMs, endMs = between.endMs, together = together))
    }

    // ---- Trips away -----------------------------------------------------------------------------

    /** Changes one trip away, keeping whatever else you'd changed about it. */
    private suspend fun editAway(trip: TripAway, change: (AwayEditEntity) -> AwayEditEntity) = noted(ChangeWhat.AWAY) { noting ->
        val saved = trip.edit?.let { db.awayEdits().byIdNow(it.id) }
        val row = change(saved ?: AwayEditEntity(startMs = trip.span.startMs, endMs = trip.span.endMs))
        noting.about = if (saved != null) { db.awayEdits().update(row); row.id } else db.awayEdits().insert(row)
    }

    /** A blank name goes back to the one worked out from where you slept. */
    suspend fun renameAway(trip: TripAway, name: String) = editAway(trip) { it.copy(name = name.trim().ifBlank { null }) }
    suspend fun setAwayDates(trip: TripAway, span: Span) = editAway(trip) { it.copy(startMs = span.startMs, endMs = span.endMs, dates = true) }
    suspend fun hideAway(trip: TripAway) = editAway(trip) { it.copy(hidden = true) }
    suspend fun bringBackAway(ids: List<Long>) = edit { ids.forEach { id -> db.awayEdits().byIdNow(id)?.let { db.awayEdits().update(it.copy(hidden = false)) } } }

    // ---- Data controls ----------------------------------------------------------------------

    /**
     * Removes everything recorded on one day: its visits (the part of an overnight stay that falls
     * on another day is kept), trips that start that day, and raw points. The day is remembered,
     * so a stay either side isn't stretched across it and its car trips aren't imported again.
     */
    suspend fun deleteDay(fromMs: Long, toMs: Long) = noted(ChangeWhat.DELETED_DAY, Span(fromMs, toMs)) { noting ->
        val day = Span(fromMs, minOf(toMs, System.currentTimeMillis()))
        if (day.ms <= 0) return@noted
        db.makeRoom(day, dropCovered = true)
        rememberCarTrips(db.trips().betweenNow(fromMs, toMs).filter { it.startMs >= fromMs })
        db.trips().deleteStartingBetween(fromMs, toMs)
        db.points().deleteBetween(fromMs, toMs)
        db.activities().deleteBetween(fromMs, toMs)
        db.sleeps().deleteBetween(fromMs, toMs)
        db.journeyMarks().allNow().filter { it.endMs > fromMs && it.startMs < toMs }.forEach { db.journeyMarks().delete(it.id) }
        val date = java.time.Instant.ofEpochMilli(day.startMs + day.ms / 2).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toEpochDay()
        db.homeWork().allNow().filter { it.day == date }.forEach { db.homeWork().delete(it.id) }
        db.removed().insertAll(listOf(RemovedEntity(startMs = day.startMs, endMs = day.endMs)))
    }

    private suspend fun rememberCarTrips(trips: List<TripEntity>) {
        val known = db.removed().externalIds().toSet()
        db.removed().insertAll(trips.filter { it.externalId != null && it.externalId !in known }
            .map { RemovedEntity(startMs = it.startMs, endMs = it.endMs, externalId = it.externalId) })
    }

    /** Raw GPS points older than [days] are deleted; visits and trips are kept. 0 = keep forever. */
    suspend fun trimPoints(days: Int) {
        if (days > 0) db.points().deleteOlderThan(System.currentTimeMillis() - days * 86_400_000L)
    }

    /** Only the ids of deleted car trips outlive this, so the mileage app's trips don't come straight back. */
    suspend fun deleteEverything() = dataLock.withLock {
        val car = db.trips().allNow().mapNotNull { it.externalId } + db.removed().externalIds()
        withContext(Dispatchers.IO) { db.clearAllTables() }
        seedIfEmpty()
        db.removed().insertAll(car.distinct().map { RemovedEntity(startMs = 0, endMs = 0, externalId = it) })
    }

    // ---- Export -----------------------------------------------------------------------------

    suspend fun exportRows(): List<ExportRow> {
        val places = db.places().allNow().associateBy { it.id }
        val cats = db.categories().allNow()
        val tree = CategoryTree(cats.map { CategoryNode(it.id, it.name, it.parentId, it.colorArgb) })
        fun pathName(id: Long?) = id?.let { tree.path(it).joinToString(" > ") { n -> n.name } }
        val visits = db.visits().allNow().map { v ->
            val p = places[v.placeId]
            val hide = p?.isPrivate == true
            ExportRow("visit", v.startMs, v.endMs, if (hide) "Private place" else p?.name,
                pathName(v.categoryOverrideId ?: p?.categoryId), null, null,
                if (hide) null else p?.lat, if (hide) null else p?.lon, note = v.note.takeUnless { hide })
        }
        val trips = db.trips().allNow().map { t ->
            ExportRow("trip", t.startMs, t.endMs, null, "Travel", runCatching { TravelMode.valueOf(t.mode) }.getOrNull(), t.distanceM, null, null)
        }
        return (visits + trips).sortedBy { it.startMs }
    }

    /** Every raw point as GPX, a month at a time. */
    suspend fun exportGpx(out: Appendable) {
        val first = db.points().firstMs() ?: 0L
        val end = System.currentTimeMillis() + 1
        Exporters.gpx(out, "LifeData export") { write ->
            var from = first
            while (from < end) { write(exportPoints(from, from + 30 * 86_400_000L)); from += 30 * 86_400_000L }
        }
    }

    /** Raw points for GPX, with anything in or near a private place left out, right out to its border. */
    suspend fun exportPoints(from: Long = 0, to: Long = Long.MAX_VALUE): List<GeoPoint> {
        val near = db.nearPrivatePlaces()
        val points = db.points().between(from, to)
        // The mileage app and the phone both record a car trip. One line through both would zigzag.
        val byCar = Covered(db.trips().betweenNow(from, to)
            .filter { t -> t.source == TripEntity.MILEAGE && points.count { it.source == TripEntity.MILEAGE && it.timeMs in t.startMs..t.endMs } >= 2 }.map { it.span })
        return points.filter { it.source == TripEntity.MILEAGE || byCar.coveredMs(Span(it.timeMs, it.timeMs + 1)) == 0L }
            .map { GeoPoint(it.timeMs, it.lat, it.lon, it.accuracyM, it.speedMps) }.filterNot { near(it.lat, it.lon) }
    }
}

/** Whether somewhere is in or near a private place, right out to its border, so its location mustn't leave the phone. */
suspend fun AppDatabase.nearPrivatePlaces(): (Double, Double) -> Boolean {
    val privates = places().allNow().filter { it.isPrivate }.map { it to Area.decode(it.area) }
    return { lat, lon ->
        privates.any { (z, border) ->
            Geo.distanceM(lat, lon, z.lat, z.lon) <= z.radiusM + 50 ||
                border != null && (Area.contains(border, lat, lon) || Area.distanceToEdgeM(border, lat, lon) <= 50)
        }
    }
}

fun GoalEntity.toGoal() = Goal(
    id, runCatching { GoalKind.valueOf(kind) }.getOrDefault(GoalKind.TIME), target, categoryId,
    mode?.let { runCatching { TravelMode.valueOf(it) }.getOrNull() }, atMost,
)


private fun joinNotes(a: String?, b: String?) = listOfNotNull(a, b).joinToString("\n").ifBlank { null }

internal fun VisitEntity.toPause() = Pause(startMs, endMs, placeId, categoryOverrideId, source, locked, note, fixed, tags)
internal fun Pause.toVisit() = VisitEntity(startMs = startMs, endMs = endMs, placeId = placeId, categoryOverrideId = categoryId, source = source, locked = locked, note = note, fixed = fixed, tags = tags)

/** Where something you've said happened can go: usually all of the time you gave, in one part. */
internal class Room(val parts: List<Span>, /** From visits it takes the place of. */ val note: String?)

/**
 * Clears [span] for something you've said happened then: visits and trips that overlap it are cut
 * back to the parts outside it, instead of being lost. A note stays with the first part. A visit you
 * corrected that lies wholly inside is worked around, unless [dropCovered] or it would leave no room
 * at all, and so is a trip you corrected unless [dropTrips]: stretching a visit over one says it
 * wasn't a trip. Trips from the mileage app keep their times. Call with [dataLock] held.
 */
internal suspend fun AppDatabase.makeRoom(span: Span, except: Long? = null, dropCovered: Boolean = false, dropTrips: Boolean = dropCovered): Room {
    val inside = mutableListOf<VisitEntity>()
    for (v in visits().betweenNow(span.startMs, span.endMs)) {
        if (v.id == except) continue
        val parts = Spans.subtract(v.span, listOf(span))
        if (parts.isEmpty()) { if (dropCovered || !v.isKept) visits().delete(v.id) else inside += v; continue }
        val rows = parts.mapIndexed { i, p ->
            // The cut edge is one you set; the other follows detection if it did before.
            val cut = (if (p.startMs != v.startMs) VisitEntity.FIXED_START else 0) or (if (p.endMs != v.endMs) VisitEntity.FIXED_END else 0)
            v.copy(id = if (i == 0) v.id else 0, startMs = p.startMs, endMs = p.endMs, note = v.note.takeIf { i == 0 }, fixed = if (v.isKept) v.fixed or cut else 0)
        }
        visits().update(rows.first())
        visits().insertAll(rows.drop(1))
    }
    // Walking about during a visit isn't a trip, unless you've said it was.
    val yours = mutableListOf<TripEntity>()
    for (t in trips().betweenNow(span.startMs, span.endMs)) {
        if (t.source == TripEntity.MILEAGE) continue
        if (t.source != "auto" && !dropTrips && Spans.subtract(t.span, listOf(span)).isEmpty()) yours += t
        else TripParts.cut(this, t, listOf(span), dropCovered = true)
    }
    val parts = Spans.subtract(span, inside.map { it.span } + yours.map { it.span })
    if (parts.isNotEmpty()) return Room(parts, null)
    inside.forEach { visits().delete(it.id) }
    yours.forEach { trips().delete(it.id) }
    return Room(listOf(span), inside.mapNotNull { it.note }.joinToString("\n").ifBlank { null })
}
