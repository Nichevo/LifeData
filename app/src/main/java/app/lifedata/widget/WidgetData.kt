package app.lifedata.widget

import android.content.Context
import app.lifedata.LifeDataApp
import app.lifedata.core.CategoryNode
import app.lifedata.core.CategoryTree
import app.lifedata.core.GoalKind
import app.lifedata.core.Goals
import app.lifedata.core.Period
import app.lifedata.core.Rollups
import app.lifedata.core.TimeEntry
import app.lifedata.core.TravelMode
import app.lifedata.core.TravelStats
import app.lifedata.core.TripInfo
import app.lifedata.data.toGoal
import app.lifedata.tracking.TrackingPrefs
import app.lifedata.tracking.TrackingService
import app.lifedata.ui.Fmt
import app.lifedata.ui.screens.goalLabel
import app.lifedata.ui.screens.modeName
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class Slice(val name: String, val color: Long, val ms: Long, val deltaMs: Long = 0)
data class GoalRow(val label: String, val value: String, val fraction: Float, val met: Boolean, val color: Long)
data class TravelRow(val mode: String, val km: Double, val deltaKm: Double)

/** Everything the widgets show, worked out once from the database. */
data class WidgetSnapshot(
    val nowPlace: String?,
    val nowCategory: String?,
    val nowColor: Long,
    val nowSinceMs: Long?,
    val nowMs: Long,
    val moving: Boolean,
    val today: List<Slice>,
    val week: List<Slice>,
    val goals: List<GoalRow>,
    val monthName: String,
    /** One value 0..1 per day of the month so far (time away from home), then nulls for days to come. */
    val month: List<Float?>,
    val monthFirstWeekday: Int,
    val travel: List<TravelRow>,
    val towns: Int,
    val longestKm: Double,
) {
    companion object {
        /** Shown in the widget picker, so you can see what each widget will look like. */
        fun sample(): WidgetSnapshot {
            val now = System.currentTimeMillis()
            return WidgetSnapshot(
                "Home", "Home", 0xFF3B6FD8, now - (15 * 60 + 32) * 60_000L, (15 * 60 + 32) * 60_000L, false,
                listOf(Slice("Home", 0xFF3B6FD8, 560 * 60_000L), Slice("Exercise", 0xFF7B5CD6, 46 * 60_000L), Slice("Travel", 0xFF1F9A8A, 25 * 60_000L)),
                listOf(
                    Slice("Home", 0xFF3B6FD8, 3490 * 60_000L, 180 * 60_000L), Slice("Work", 0xFFE07A2E, 1470 * 60_000L, -75 * 60_000L),
                    Slice("Exercise", 0xFF7B5CD6, 220 * 60_000L, 50 * 60_000L), Slice("Shopping", 0xFFC2417A, 125 * 60_000L, 20 * 60_000L),
                    Slice("Travel", 0xFF1F9A8A, 375 * 60_000L, -35 * 60_000L),
                ),
                listOf(GoalRow("Exercise: 3 visits a week", "2", 0.67f, false, 0xFF7B5CD6), GoalRow("Walking: 15 km a week", "9.0 km", 0.6f, false, 0xFF1F9A8A)),
                "December", List(31) { i -> if (i < 13) listOf(0.2f, 0.6f, 0.4f, 0.9f, 0.1f)[i % 5] else null }, 1,
                listOf(TravelRow("Walking", 38.0, 6.0), TravelRow("Cycling", 12.0, -3.0), TravelRow("Driving", 412.0, -40.0)),
                3, 64.0,
            )
        }

        suspend fun load(context: Context): WidgetSnapshot {
            val app = context.applicationContext as LifeDataApp
            val db = app.db
            val zone = ZoneId.systemDefault()
            val now = System.currentTimeMillis()
            val tree = CategoryTree(db.categories().allNow().map { CategoryNode(it.id, it.name, it.parentId, it.colorArgb) })
            val places = db.places().allNow().associateBy { it.id }
            val visits = db.visits().allNow()
            val tripRows = db.trips().allNow()
            val entries = visits.map { TimeEntry(it.startMs, it.endMs, it.categoryOverrideId ?: places[it.placeId]?.categoryId ?: CategoryTree.OTHER_ID, it.placeId) } +
                tripRows.map { TimeEntry(it.startMs, it.endMs, CategoryTree.TRAVEL_ID, null) }
            val trips = tripRows.map { TripInfo(it.startMs, it.endMs, it.distanceM, runCatching { TravelMode.valueOf(it.mode) }.getOrDefault(TravelMode.UNKNOWN)) }
            val prefs = TrackingPrefs(context)
            val still = prefs.enabled && prefs.mode == TrackingService.MODE_STILL

            // Where you are now: the latest visit, if nothing has happened since.
            val lastVisit = visits.maxByOrNull { it.endMs }
            val lastTripEnd = tripRows.maxOfOrNull { it.endMs } ?: 0
            val current = lastVisit?.takeIf { still && it.endMs >= lastTripEnd && now - it.endMs < 24 * 3_600_000L }
            val curCat = current?.let { it.categoryOverrideId ?: places[it.placeId]?.categoryId }
            // Count the current stay up to now, as the app does.
            val live = if (current != null) entries.map { if (it.placeId == current.placeId && it.endMs == current.endMs) it.copy(endMs = now) else it } else entries

            val rollups = Rollups(tree, zone)
            val today = LocalDate.now(zone)
            val dayTotals = rollups.totals(live, today, Period.DAY, upToMs = now).filter { it.ms > 0 }
            val weekTotals = rollups.totals(live, today, Period.WEEK, upToMs = now).filter { it.ms > 0 || it.previousMs > 0 }
            val wk = rollups.rangeContaining(today, Period.WEEK)
            val wkRange = wk.startMs(zone) to wk.endMs(zone)
            val goals = db.goals().allNow().map { it.toGoal() }.map { g ->
                val p = Goals.progress(g, live, trips, tree, wkRange)
                val value = when (g.kind) {
                    GoalKind.TIME -> Fmt.duration((p.value * 3_600_000).toLong())
                    GoalKind.VISITS -> "%.0f".format(p.value)
                    GoalKind.DISTANCE -> "%.1f km".format(p.value)
                }
                val color = if (g.kind == GoalKind.DISTANCE) 0xFF1F9A8A else g.categoryId?.let { tree.byId[it]?.colorArgb } ?: 0xFF9AA0A6
                GoalRow(goalLabel(g, g.categoryId?.let { tree.byId[it]?.name }), value, p.fraction.toFloat(), p.met, color)
            }

            // Month heatmap: time away from home each day, 10h or more is darkest.
            val first = today.withDayOfMonth(1)
            val month = (0 until today.lengthOfMonth()).map { i ->
                val d = first.plusDays(i.toLong())
                if (d.isAfter(today)) null else {
                    val s = d.atStartOfDay(zone).toInstant().toEpochMilli()
                    val e = minOf(now, d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
                    val away = live.filter { !tree.isWithin(it.categoryId, 1L) }.sumOf { (minOf(it.endMs, e) - maxOf(it.startMs, s)).coerceAtLeast(0) }
                    (away / (10 * 3_600_000f)).coerceIn(0f, 1f)
                }
            }

            val mo = rollups.rangeContaining(today, Period.MONTH)
            val prevMo = rollups.previous(mo, Period.MONTH)
            val elapsed = now - mo.startMs(zone)
            val modes = TravelStats.byMode(trips, mo.startMs(zone) to now, prevMo.startMs(zone) to prevMo.startMs(zone) + elapsed)
            val placeIds = live.filter { it.placeId != null && it.endMs > mo.startMs(zone) }.mapNotNull { it.placeId }.toSet()
            val towns = placeIds.mapNotNull { places[it]?.city?.takeIf { c -> c.isNotBlank() } }.toSet().size

            return WidgetSnapshot(
                nowPlace = current?.let { places[it.placeId]?.name },
                nowCategory = curCat?.let { c -> tree.path(c).joinToString(" › ") { it.name } },
                nowColor = curCat?.let { tree.byId[it]?.colorArgb } ?: 0xFF9AA0A6,
                nowSinceMs = current?.startMs,
                nowMs = current?.let { now - it.startMs } ?: 0,
                moving = prefs.enabled && prefs.mode != TrackingService.MODE_STILL,
                today = dayTotals.map { Slice(it.category.name, it.category.colorArgb, it.ms) },
                week = weekTotals.map { Slice(it.category.name, it.category.colorArgb, it.ms, it.deltaMs) },
                goals = goals,
                monthName = today.format(DateTimeFormatter.ofPattern("MMMM")),
                month = month,
                monthFirstWeekday = first.dayOfWeek.value,
                travel = modes.filter { it.mode != TravelMode.UNKNOWN || it.distanceM > 0 }.take(3)
                    .map { TravelRow(modeName(it.mode), it.distanceM / 1000, (it.distanceM - it.previousDistanceM) / 1000) },
                towns = towns,
                longestKm = trips.filter { it.startMs >= mo.startMs(zone) }.maxOfOrNull { it.distanceM / 1000 } ?: 0.0,
            )
        }
    }
}
