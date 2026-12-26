package app.lifedata.widget

import android.content.Context
import app.lifedata.LifeDataApp
import app.lifedata.core.CategoryNode
import app.lifedata.core.CategoryTree
import app.lifedata.core.GoalKind
import app.lifedata.core.Goals
import app.lifedata.core.Period
import app.lifedata.connect.SleepSync
import app.lifedata.core.Rollups
import app.lifedata.data.ShownTime
import app.lifedata.core.TravelMode
import app.lifedata.core.TravelStats
import app.lifedata.data.TimeSpent
import app.lifedata.data.worked
import app.lifedata.data.toGoal
import app.lifedata.tracking.TrackingPrefs
import app.lifedata.tracking.TrackingService
import app.lifedata.ui.Fmt
import app.lifedata.ui.screens.goalLabel
import app.lifedata.ui.screens.modeName
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class Slice(val name: String, val color: Long, val ms: Long, val deltaMs: Long = 0)
data class GoalRow(val label: String, val value: String, val fraction: Float, val met: Boolean, val color: Long)
data class TravelRow(val mode: String, val km: Double, val deltaKm: Double)
/** A coloured stretch of today's strip, as fractions of the day. */
data class DaySeg(val from: Float, val to: Float, val color: Long)
data class VisitRow(val name: String, val startMs: Long, val ms: Long, val now: Boolean, val color: Long)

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
    // Packed day and week widgets.
    val daySegs: List<DaySeg> = emptyList(),
    val nowFrac: Float = 0f,
    val dayVisits: List<VisitRow> = emptyList(),
    val dayPlaces: Int = 0,
    val dayKm: Double = 0.0,
    val dayOutMs: Long = 0,
    /** This month so far by category, with the change from the same point last month. */
    val monthTotals: List<Slice> = emptyList(),
    /** Hours out of home for each day of this week, Monday first; null for days to come. */
    val outByDay: List<Float?> = emptyList(),
    val weekKm: Double = 0.0,
    val weekKmDelta: Double = 0.0,
    val weekPlaces: Int = 0,
) {
    companion object {
        /** For when the data can't be read: blank, never the picker's made-up figures. */
        fun empty() = WidgetSnapshot(
            nowPlace = null, nowCategory = null, nowColor = 0xFF9AA0A6, nowSinceMs = null, nowMs = 0, moving = false,
            today = emptyList(), week = emptyList(), goals = emptyList(), monthName = "", month = emptyList(), monthFirstWeekday = 1,
            travel = emptyList(), towns = 0, longestKm = 0.0,
        )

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
                daySegs = listOf(
                    DaySeg(0f, 0.34f, 0xFF3B6FD8), DaySeg(0.34f, 0.36f, 0xFF1F9A8A), DaySeg(0.36f, 0.47f, 0xFFC2417A),
                    DaySeg(0.47f, 0.49f, 0xFF1F9A8A), DaySeg(0.49f, 0.6f, 0xFF3B6FD8), DaySeg(0.6f, 0.62f, 0xFF1F9A8A),
                    DaySeg(0.62f, 0.68f, 0xFF7B5CD6), DaySeg(0.68f, 0.7f, 0xFF1F9A8A), DaySeg(0.7f, 0.79f, 0xFF3B6FD8),
                ),
                nowFrac = 0.79f,
                dayVisits = listOf(
                    VisitRow("Home", now - 108 * 60_000L, 108 * 60_000L, true, 0xFF3B6FD8),
                    VisitRow("Les Mills", now - 245 * 60_000L, 65 * 60_000L, false, 0xFF7B5CD6),
                    VisitRow("Home", now - 430 * 60_000L, 165 * 60_000L, false, 0xFF3B6FD8),
                    VisitRow("Pak'nSave", now - 640 * 60_000L, 195 * 60_000L, false, 0xFFC2417A),
                ),
                dayPlaces = 4, dayKm = 3.1, dayOutMs = 380 * 60_000L,
                monthTotals = listOf(
                    Slice("Home", 0xFF3B6FD8, 196 * 3_600_000L, 8 * 3_600_000L), Slice("Work", 0xFFE07A2E, 61 * 3_600_000L, -5 * 3_600_000L),
                    Slice("Exercise", 0xFF7B5CD6, 520 * 60_000L, 95 * 60_000L), Slice("Shopping", 0xFFC2417A, 340 * 60_000L, -40 * 60_000L),
                    Slice("Travel", 0xFF1F9A8A, 13 * 3_600_000L, 70 * 60_000L),
                ),
                outByDay = listOf(9.5f, 10.2f, 8.8f, 3.1f, 9.9f, 5.4f, 6.3f),
                weekKm = 96.0, weekKmDelta = 12.0, weekPlaces = 14,
            )
        }

        suspend fun load(context: Context): WidgetSnapshot {
            val app = context.applicationContext as LifeDataApp
            val db = app.db
            val now = System.currentTimeMillis()
            val tree = CategoryTree(db.categories().allNow().map { CategoryNode(it.id, it.name, it.parentId, it.colorArgb) })
            val places = db.places().allNow().associateBy { it.id }
            val visits = db.visits().allNow()
            val tripRows = db.trips().allNow()
            val days = TimeSpent.days(visits, places.values.toList())
            val entries = TimeSpent.entries(visits, tripRows, places.values.toList())
            val trips = TimeSpent.trips(tripRows)
            val prefs = TrackingPrefs(context)
            val still = prefs.stillHere

            // Where you are now: the latest visit, if nothing has happened since.
            val lastVisit = visits.maxByOrNull { it.endMs }
            val lastTripEnd = tripRows.maxOfOrNull { it.endMs } ?: 0
            val current = lastVisit?.takeIf { still && it.endMs >= lastTripEnd && now - it.endMs < 24 * 3_600_000L }
            val curCat = current?.let { it.categoryOverrideId ?: places[it.placeId]?.categoryId }
            // Count the current stay up to now, as the app does.
            val live = if (current != null) entries.map { if (it.placeId == current.placeId && it.endMs == current.endMs) it.copy(endMs = now) else it } else entries

            // Totals and today's strip show sleep apart and work from home as Work; places and time out are worked out from the visits themselves.
            val slept = db.sleeps().allNow().map { it.toCore() }
            val shown = ShownTime(live, Rollups(tree, days), tree, if (SleepSync.apart(context)) slept else emptyList(), db.homeWork().allNow().worked(), slept)
            val rollups = shown.rollups
            val today = LocalDate.now()
            val dayTotals = rollups.totals(shown.entries, today, Period.DAY, upToMs = now).filter { it.ms > 0 }
            val weekTotals = rollups.totals(shown.entries, today, Period.WEEK, upToMs = now).filter { it.ms > 0 || it.previousMs > 0 }
            val wk = rollups.rangeContaining(today, Period.WEEK)
            val wkRange = wk.startMs(days) to wk.endMs(days)
            val goals = db.goals().allNow().map { it.toGoal() }.map { g ->
                val p = Goals.progress(g, live, trips, shown.tree, wkRange, shown.entries)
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
                    val s = days.startOf(d)
                    val e = minOf(now, days.startOf(d.plusDays(1)))
                    val away = live.filter { !tree.isWithin(it.categoryId, 1L) }.sumOf { (minOf(it.endMs, e) - maxOf(it.startMs, s)).coerceAtLeast(0) }
                    (away / (10 * 3_600_000f)).coerceIn(0f, 1f)
                }
            }

            val mo = rollups.rangeContaining(today, Period.MONTH)
            val prevMo = rollups.previous(mo, Period.MONTH)
            val elapsed = now - mo.startMs(days)
            val modes = TravelStats.byMode(trips, mo.startMs(days) to now, prevMo.startMs(days) to prevMo.startMs(days) + elapsed)
            val placeIds = live.filter { it.placeId != null && it.endMs > mo.startMs(days) }.mapNotNull { it.placeId }.toSet()
            val towns = placeIds.mapNotNull { places[it]?.city?.takeIf { c -> c.isNotBlank() } }.toSet().size

            // Today's strip and latest visits.
            val dayStart = days.startOf(today)
            val dayEnd = days.startOf(today.plusDays(1))
            val dayLen = (dayEnd - dayStart).toFloat()
            fun colorOf(cat: Long) = shown.tree.path(cat).firstOrNull()?.colorArgb ?: tree.byId[cat]?.colorArgb ?: 0xFF9AA0A6
            val todays = live.filter { it.endMs > dayStart && it.startMs < dayEnd }.sortedBy { it.startMs }
            val daySegs = shown.entries.filter { it.endMs > dayStart && it.startMs < dayEnd }.sortedBy { it.startMs }.map { DaySeg(((maxOf(it.startMs, dayStart) - dayStart) / dayLen), ((minOf(it.endMs, dayEnd, now) - dayStart) / dayLen), colorOf(it.categoryId)) }
                .filter { it.to > it.from }
            val todayVisitEntries = todays.filter { it.placeId != null }
            val dayVisits = todayVisitEntries.reversed().take(4).map { e ->
                VisitRow(places[e.placeId]?.name ?: "Somewhere", e.startMs, minOf(e.endMs, now) - maxOf(e.startMs, dayStart),
                    current != null && e.placeId == current.placeId && e.endMs == now, colorOf(e.categoryId))
            }
            val dayTrips = tripRows.filter { it.endMs > dayStart && it.startMs < dayEnd }
            val outMs = { s0: Long, e0: Long -> live.filter { it.placeId == null || !tree.isWithin(it.categoryId, 1L) }
                .sumOf { (minOf(it.endMs, e0) - maxOf(it.startMs, s0)).coerceAtLeast(0) } }
            val monthTotals = rollups.totals(shown.entries, today, Period.MONTH, upToMs = now).filter { it.ms > 0 || it.previousMs > 0 }
            val weekStart = wk.start
            val outByDay = (0 until 7).map { i ->
                val d = weekStart.plusDays(i.toLong())
                if (d.isAfter(today)) null else {
                    val s0 = days.startOf(d)
                    val e0 = minOf(now, days.startOf(d.plusDays(1)))
                    outMs(s0, e0) / 3_600_000f
                }
            }
            val wkStartMs = wkRange.first
            val prevWkStart = wkStartMs - 7 * 86_400_000L
            val weekKm = tripRows.filter { it.startMs >= wkStartMs }.sumOf { it.distanceM } / 1000
            val prevWeekKm = tripRows.filter { it.startMs >= prevWkStart && it.startMs < prevWkStart + (now - wkStartMs) }.sumOf { it.distanceM } / 1000

            return WidgetSnapshot(
                daySegs = daySegs,
                nowFrac = ((now - dayStart) / dayLen).coerceIn(0f, 1f),
                dayVisits = dayVisits,
                dayPlaces = todayVisitEntries.mapNotNull { it.placeId }.toSet().size,
                dayKm = dayTrips.sumOf { it.distanceM } / 1000,
                dayOutMs = outMs(dayStart, minOf(now, dayEnd)),
                monthTotals = monthTotals.map { Slice(it.category.name, it.category.colorArgb, it.ms, it.deltaMs) },
                outByDay = outByDay,
                weekKm = weekKm,
                weekKmDelta = weekKm - prevWeekKm,
                weekPlaces = live.filter { it.placeId != null && it.endMs > wkStartMs }.mapNotNull { it.placeId }.toSet().size,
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
                longestKm = trips.filter { it.startMs >= mo.startMs(days) }.maxOfOrNull { it.distanceM / 1000 } ?: 0.0,
            )
        }
    }
}
