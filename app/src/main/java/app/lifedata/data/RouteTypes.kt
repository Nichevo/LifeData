package app.lifedata.data

import app.lifedata.core.ChangeWhat
import app.lifedata.core.Journey
import app.lifedata.core.RouteRule
import app.lifedata.core.RouteRules
import app.lifedata.core.Routes
import app.lifedata.core.TravelMode

fun RouteRuleEntity.toCore(): RouteRule? = TravelMode.entries.firstOrNull { it.name == mode }?.let { RouteRule(placeA, placeB, it) }

/** Whether [t] could have been made by [mode], going by its fixes where they're still kept. */
internal suspend fun AppDatabase.fits(t: TripEntity, mode: TravelMode): Boolean =
    RouteRules.fits(mode, t.distanceM, t.endMs - t.startMs, points().between(t.startMs, t.endMs + 1).filter { it.accuracyM <= 50f }.mapNotNull { it.speedMps })

/** What to ask after you correct a trip on a route you repeat. */
data class RouteOffer(
    val fromId: Long, val toId: Long, val mode: TravelMode, val was: TravelMode,
    /** Trips on this route, either way, that LifeData also called [was] and that could have been [mode]. */
    val earlier: List<Long>, val slowestKmh: Double, val fastestKmh: Double,
)

/** You changed [trip] from [was] to [mode]. Null unless it's most of a journey you've made a few times, and not already always [mode]. */
suspend fun Repository.routeOffer(trip: TripEntity, was: TravelMode, mode: TravelMode): RouteOffer? {
    if (was == mode || mode == TravelMode.UNKNOWN) return null
    val rows = db.trips().allNow().associateBy { it.id }
    val t = saved(trip) ?: return null
    val journeys = Derived.journeys(db.visits().allNow(), rows.values.toList(), db.places().allNow(), db.journeyMarks().allNow())
    val mine = journeys.firstOrNull { j -> RouteRules.mainLeg(j).tripId == t.id } ?: return null
    val from = mine.fromId ?: return null; val to = mine.toId ?: return null
    if (from == to || db.routeRules().allNow().any { it.toCore()?.let { r -> r.covers(from, to) && r.mode == mode } == true }) return null
    val route = RouteRule(from, to, mode)
    val same: List<Journey> = journeys.filter { route.covers(it.fromId, it.toId) }
    if (same.size < Routes.MIN_RUNS - 1) return null
    val earlier = same.mapNotNull { rows[RouteRules.mainLeg(it).tripId] }.filter { it.id != t.id && it.source == "auto" && it.mode == was.name && db.fits(it, mode) }
    val speeds = earlier.map { it.distanceM / 1000 / ((it.endMs - it.startMs) / 3_600_000.0) }
    return RouteOffer(from, to, mode, was, earlier.map { it.id }, speeds.minOrNull() ?: 0.0, speeds.maxOrNull() ?: 0.0)
}

/** From now on, trips between two places are always [mode], or judged each time again with null. Trips so far stay as they are. */
suspend fun Repository.setRouteRule(fromId: Long, toId: Long, mode: TravelMode?) = noted(ChangeWhat.ROUTE) {
    db.routeRules().allNow().filter { RouteRule(fromId, toId, TravelMode.UNKNOWN).covers(it.placeA, it.placeB) }.forEach { db.routeRules().delete(it.id) }
    if (mode != null) db.routeRules().insert(RouteRuleEntity(placeA = fromId, placeB = toId, mode = mode.name))
}

/** You've said these trips were [mode] too. They're kept like any other correction. */
suspend fun Repository.setTripModes(ids: List<Long>, mode: TravelMode) = noted(ChangeWhat.TRIP_TYPE) {
    ids.mapNotNull { db.trips().byIdNow(it) }.forEach { t -> db.trips().update(t.copy(mode = mode.name, source = if (t.source == TripEntity.MILEAGE) t.source else "manual")) }
}

/** After one place is merged into another. Call with [dataLock] held. */
internal suspend fun Repository.movePlaceInRules(from: Long, into: Long) {
    val rules = db.routeRules().allNow()
    fun moved(r: RouteRuleEntity) = r.copy(placeA = if (r.placeA == from) into else r.placeA, placeB = if (r.placeB == from) into else r.placeB)
    for (r in rules.filter { it.placeA == from || it.placeB == from }) {
        db.routeRules().delete(r.id)
        val m = moved(r)
        // What you'd said about the place that stays wins.
        val known = db.routeRules().allNow().any { RouteRule(it.placeA, it.placeB, TravelMode.UNKNOWN).covers(m.placeA, m.placeB) }
        if (m.placeA != m.placeB && !known) db.routeRules().insert(m.copy(id = 0))
    }
}
