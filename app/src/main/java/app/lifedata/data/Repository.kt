package app.lifedata.data

import app.lifedata.core.CategoryNode
import app.lifedata.core.CategoryTree
import app.lifedata.core.ExportRow
import app.lifedata.core.GeoPoint
import app.lifedata.core.TimeEntry
import app.lifedata.core.TravelMode
import app.lifedata.core.Goal
import app.lifedata.core.GoalKind
import app.lifedata.core.TripInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

class Repository(val db: AppDatabase) {

    val tree: Flow<CategoryTree> = db.categories().all().map { list ->
        CategoryTree(list.map { CategoryNode(it.id, it.name, it.parentId, it.colorArgb) })
    }

    val places: Flow<List<PlaceEntity>> = db.places().all()

    /** Everything as category-tagged time, the input for every summary screen. */
    val timeEntries: Flow<List<TimeEntry>> = combine(db.visits().all(), db.trips().all(), places) { visits, trips, places ->
        val placeCat = places.associate { it.id to it.categoryId }
        visits.map { v ->
            TimeEntry(v.startMs, v.endMs, v.categoryOverrideId ?: placeCat[v.placeId] ?: CategoryTree.OTHER_ID, v.placeId)
        } + trips.map { t -> TimeEntry(t.startMs, t.endMs, CategoryTree.TRAVEL_ID, null) }
    }

    val trips: Flow<List<TripInfo>> = db.trips().all().map { list ->
        list.map { TripInfo(it.startMs, it.endMs, it.distanceM, runCatching { TravelMode.valueOf(it.mode) }.getOrDefault(TravelMode.UNKNOWN)) }
    }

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

    // ---- Corrections ------------------------------------------------------------------------

    suspend fun reclassifyVisit(visit: VisitEntity, categoryId: Long) =
        db.visits().update(visit.copy(categoryOverrideId = categoryId, locked = true))

    suspend fun deleteVisit(visit: VisitEntity) = db.visits().delete(visit.id)

    suspend fun updatePlace(place: PlaceEntity) = db.places().update(place)

    /** Renaming a place "Home" or "Work" also files it there, unless you've picked a category yourself. */
    suspend fun renamePlace(place: PlaceEntity, name: String) {
        val cat = when (name.lowercase()) { "home" -> 1L; "work" -> 2L; else -> null }
        db.places().update(
            if (cat != null && !place.categoryUserSet) place.copy(name = name, categoryId = cat) else place.copy(name = name)
        )
    }

    /** One-off tidy: places already called Home/Work but still filed under Other. */
    suspend fun fixHomeWorkCategories() {
        db.places().allNow().filter { !it.categoryUserSet && (it.categoryId == null || it.categoryId == CategoryTree.OTHER_ID) }
            .forEach { p -> if (p.name.equals("home", true) || p.name.equals("work", true)) renamePlace(p, p.name) }
    }

    /**
     * Saves (or clears, when [corners] is empty) the border around a place. Other places
     * inside the new border are folded into it, so every building on a campus becomes one place.
     * Returns how many places were folded in.
     */
    suspend fun setPlaceArea(place: PlaceEntity, corners: List<Pair<Double, Double>>): Int {
        if (corners.size < 3) { db.places().update(place.copy(area = null)); return 0 }
        val keepPin = app.lifedata.core.Area.contains(corners, place.lat, place.lon)
        val (lat, lon) = if (keepPin) place.lat to place.lon else app.lifedata.core.Area.centre(corners)
        db.places().update(place.copy(area = app.lifedata.core.Area.encode(corners), lat = lat, lon = lon))
        val others = db.places().allNow().filter { it.id != place.id && it.area == null && app.lifedata.core.Area.contains(corners, it.lat, it.lon) }
        others.forEach { mergePlaces(it, place) }
        joinVisits(place.id)
        return others.size
    }

    /**
     * A suggested border from the last [days] days: fixes during visits to this place and to
     * places within 500 m of it (other buildings on the site), and on short walks between them.
     */
    suspend fun suggestBorder(place: PlaceEntity, days: Int = 60): List<Pair<Double, Double>>? {
        val since = System.currentTimeMillis() - days * 86_400_000L
        val nearIds = db.places().allNow().filter { app.lifedata.core.Geo.distanceM(it.lat, it.lon, place.lat, place.lon) <= 500 }.map { it.id }.toSet() + place.id
        val stays = db.visits().allNow().filter { it.placeId in nearIds && it.endMs > since }.sortedBy { it.startMs }
        if (stays.isEmpty()) return null
        // Visits plus the gaps between back-to-back ones under 45 min (walking between buildings).
        val windows = stays.map { it.startMs to it.endMs } +
            stays.zipWithNext().filter { (a, b) -> b.startMs - a.endMs in 0..45 * 60_000L }.map { (a, b) -> a.endMs to b.startMs }
        val pts = windows.flatMap { (s, e) -> db.points().between(s, e + 1) }
            .filter { app.lifedata.core.Geo.distanceM(it.lat, it.lon, place.lat, place.lon) <= 800 }
            .map { app.lifedata.core.TrackPoint(it.timeMs, it.lat, it.lon, it.accuracyM, it.speedMps, null) }
        return app.lifedata.core.BoundarySuggest.border(pts)
    }

    /** A suggested zone: where you sit still longest during visits here, leaving out walks. Returns corners and share of time. */
    suspend fun suggestZone(place: PlaceEntity, days: Int = 30): Pair<List<Pair<Double, Double>>, Double>? {
        val since = System.currentTimeMillis() - days * 86_400_000L
        val border = app.lifedata.core.Area.decode(place.area)
        val still = db.visits().allNow().filter { it.placeId == place.id && it.endMs > since }.flatMap { v ->
            val end = minOf(v.endMs, System.currentTimeMillis())
            val pts = db.points().between(v.startMs, end + 1).map { app.lifedata.core.TrackPoint(it.timeMs, it.lat, it.lon, it.accuracyM, it.speedMps, null) }
            val walks = app.lifedata.core.SiteBreakdown.of(pts, v.startMs, end, emptyList()).walks
            pts.filter { p -> walks.none { p.timeMs in it.startMs..it.endMs } && (border == null || app.lifedata.core.Area.contains(border, p.lat, p.lon)) }
        }
        return app.lifedata.core.BoundarySuggest.zone(still)
    }

    /** Adds, redraws or (with no corners) removes a named zone inside a place, e.g. "Desk". */
    suspend fun setPlaceZone(place: PlaceEntity, oldName: String?, name: String, corners: List<Pair<Double, Double>>) {
        val fresh = db.places().allNow().firstOrNull { it.id == place.id } ?: place
        val zones = app.lifedata.core.SiteBreakdown.decode(fresh.zones).filter { it.name != oldName && it.name != name }
        val next = if (corners.size >= 3) zones + app.lifedata.core.Zone(app.lifedata.core.SiteBreakdown.clean(name), corners) else zones
        db.places().update(fresh.copy(zones = app.lifedata.core.SiteBreakdown.encode(next).ifBlank { null }))
    }

    /** Back-to-back visits to one place under 45 min apart become one; the walks between are dropped. */
    private suspend fun joinVisits(placeId: Long) {
        val visits = db.visits().allNow().filter { it.placeId == placeId }.sortedBy { it.startMs }
        var cur: VisitEntity? = null
        for (v in visits) {
            val c = cur
            if (c != null && v.startMs - c.endMs in 0 until 45 * 60_000L && c.categoryOverrideId == v.categoryOverrideId) {
                db.trips().deleteStartingBetween(c.endMs - 60_000, v.startMs)
                val joined = c.copy(endMs = maxOf(c.endMs, v.endMs), note = listOfNotNull(c.note, v.note).joinToString("\n").ifBlank { null })
                db.visits().update(joined); db.visits().delete(v.id)
                cur = joined
            } else cur = v
        }
    }

    /** You said how you really travelled; marked manual so re-processing keeps it. */
    suspend fun setTripMode(trip: app.lifedata.data.TripEntity, mode: app.lifedata.core.TravelMode) =
        db.trips().update(trip.copy(mode = mode.name, source = if (trip.source == "mileagelog") trip.source else "manual"))

    /**
     * Makes [first] and [second] one trip: the stop between them becomes a pause. Visits in
     * the gap are removed, and the joined trip is marked manual so re-processing keeps it.
     */
    suspend fun joinTrips(first: app.lifedata.data.TripEntity, second: app.lifedata.data.TripEntity) {
        val (a, b) = if (first.startMs <= second.startMs) first to second else second to first
        db.visits().betweenNow(a.endMs - 60_000, b.startMs + 60_000)
            .filter { it.startMs >= a.endMs - 60_000 && it.endMs <= b.startMs + 60_000 }
            .forEach { db.visits().delete(it.id) }
        db.trips().betweenNow(a.endMs, b.startMs).filter { it.id != a.id && it.id != b.id && it.startMs >= a.endMs && it.endMs <= b.startMs }
            .forEach { db.trips().delete(it.id) }
        db.trips().delete(b.id)
        db.trips().update(a.copy(endMs = maxOf(a.endMs, b.endMs), distanceM = a.distanceM + b.distanceM, source = "manual"))
    }

    /** Merge [from] into [into]: all its visits move over and [from] is removed. */
    suspend fun mergePlaces(from: PlaceEntity, into: PlaceEntity) {
        db.visits().movePlace(from.id, into.id)
        db.places().delete(from.id)
        // A spot just next door (GPS drift at home, say) should match [into] from now on too,
        // so widen its catch area to reach it, within reason.
        val d = app.lifedata.core.Geo.distanceM(from.lat, from.lon, into.lat, into.lon)
        if (into.area == null && d <= 250 && d + 25 > into.radiusM) {
            val fresh = db.places().allNow().firstOrNull { it.id == into.id } ?: into
            db.places().update(fresh.copy(radiusM = d + 25))
        }
    }

    /** Finds or creates a category path such as [Shopping, Supermarkets]; returns the last id. */
    suspend fun ensurePath(names: List<String>): Long? {
        var parent: Long? = null
        for ((i, n) in names.withIndex()) {
            val found = db.categories().find(n, parent)
            parent = found?.id ?: run {
                if (i == 0) return null // never invent new top-level categories
                val color = db.categories().allNow().first { it.id == parent }.colorArgb
                db.categories().insert(CategoryEntity(name = n, parentId = parent, colorArgb = color))
            }
        }
        return parent
    }

    suspend fun addGroup(name: String, parentId: Long, colorArgb: Long): Long =
        db.categories().insert(CategoryEntity(name = name, parentId = parentId, colorArgb = colorArgb))

    suspend fun addManualVisit(placeId: Long, startMs: Long, endMs: Long) =
        db.visits().insertAll(listOf(VisitEntity(startMs = startMs, endMs = endMs, placeId = placeId, source = "manual", locked = true)))

    /** New start/end times for one visit; the visit is then kept as you set it. */
    suspend fun setVisitTimes(visit: VisitEntity, startMs: Long, endMs: Long) =
        db.visits().update(visit.copy(startMs = startMs, endMs = endMs, locked = true))

    /** Cuts one visit into two at [atMs]; both halves are kept as you set them. */
    suspend fun splitVisit(visit: VisitEntity, atMs: Long) {
        if (atMs <= visit.startMs || atMs >= visit.endMs) return
        db.visits().update(visit.copy(endMs = atMs, locked = true))
        db.visits().insertAll(listOf(visit.copy(id = 0, startMs = atMs, locked = true, source = "manual")))
    }

    /** Says this visit was really at another place (only this visit, not the whole place). */
    suspend fun changeVisitPlace(visit: VisitEntity, placeId: Long) =
        db.visits().update(visit.copy(placeId = placeId, categoryOverrideId = null, locked = true))

    /** A brand new place from a point on the map, so a missed visit can be added there. */
    suspend fun addPlace(name: String, lat: Double, lon: Double, categoryId: Long?): Long =
        db.places().insert(PlaceEntity(name = name, lat = lat, lon = lon, radiusM = 75.0, categoryId = categoryId, categoryUserSet = categoryId != null))

    suspend fun setNote(visit: VisitEntity, note: String?) =
        db.visits().update(visit.copy(note = note?.trim()?.ifBlank { null }))

    // ---- Data controls ----------------------------------------------------------------------

    /** Removes everything recorded on one day (visits and trips that start that day, and raw points). */
    suspend fun deleteDay(fromMs: Long, toMs: Long) {
        db.visits().deleteStartingBetween(fromMs, toMs)
        db.trips().deleteStartingBetween(fromMs, toMs)
        db.points().deleteBetween(fromMs, toMs)
        db.activities().deleteBetween(fromMs, toMs)
    }

    /** Raw GPS points older than [days] are deleted; visits and trips are kept. 0 = keep forever. */
    suspend fun trimPoints(days: Int) {
        if (days > 0) db.points().deleteOlderThan(System.currentTimeMillis() - days * 86_400_000L)
    }

    suspend fun deleteEverything() { db.clearAllTables(); seedIfEmpty() }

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
                if (hide) null else p?.lat, if (hide) null else p?.lon)
        }
        val trips = db.trips().allNow().map { t ->
            ExportRow("trip", t.startMs, t.endMs, null, "Travel", runCatching { TravelMode.valueOf(t.mode) }.getOrNull(), t.distanceM, null, null)
        }
        return (visits + trips).sortedBy { it.startMs }
    }

    /** Raw points for GPX, with anything inside a private zone left out. */
    suspend fun exportPoints(from: Long = 0, to: Long = Long.MAX_VALUE): List<GeoPoint> {
        val privates = db.places().allNow().filter { it.isPrivate }
        return db.points().between(from, to).map { GeoPoint(it.timeMs, it.lat, it.lon, it.accuracyM, it.speedMps) }
            .filter { p -> privates.none { z -> app.lifedata.core.Geo.distanceM(p.lat, p.lon, z.lat, z.lon) <= z.radiusM + 50 } }
    }
}

fun GoalEntity.toGoal() = Goal(
    id, runCatching { GoalKind.valueOf(kind) }.getOrDefault(GoalKind.TIME), target, categoryId,
    mode?.let { runCatching { TravelMode.valueOf(it) }.getOrNull() }, atMost,
)
