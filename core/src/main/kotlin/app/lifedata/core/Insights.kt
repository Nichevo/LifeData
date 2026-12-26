package app.lifedata.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.TemporalAdjusters

/** All-time numbers for one place. */
data class PlaceStats(
    val totalMs: Long,
    val visits: Int,
    val firstMs: Long,
    val lastMs: Long,
    val averageMs: Long,
    val longestMs: Long,
    /** Day of the week with the most time there. */
    val busiestDay: DayOfWeek,
    /** Hour of the day you most often arrive. */
    val usualArrivalHour: Int,
)

object PlaceStatsCalc {
    /** [visits] are start/end pairs in ms. Returns null when there are none. */
    fun of(visits: List<Pair<Long, Long>>, days: LocalDays): PlaceStats? {
        if (visits.isEmpty()) return null
        val durations = visits.map { (s, e) -> (e - s).coerceAtLeast(0) }
        val total = durations.sum()
        val byDay = visits.groupBy { days.at(it.first).dayOfWeek }
            .mapValues { (_, v) -> v.sumOf { (s, e) -> e - s } }
        val arrivalHour = visits.groupingBy { days.at(it.first).hour }.eachCount()
            .maxByOrNull { it.value }!!.key
        return PlaceStats(
            totalMs = total,
            visits = visits.size,
            firstMs = visits.minOf { it.first },
            lastMs = visits.maxOf { it.second },
            averageMs = total / visits.size,
            longestMs = durations.max(),
            busiestDay = byDay.maxByOrNull { it.value }!!.key,
            usualArrivalHour = arrivalHour,
        )
    }
}

/** A trip as the stats need it. */
data class TripInfo(val startMs: Long, val endMs: Long, val distanceM: Double, val mode: TravelMode)

data class ModeTotal(val mode: TravelMode, val distanceM: Double, val ms: Long, val trips: Int, val previousDistanceM: Double, /** The change over the hours recorded in both periods. Null when there are none. */ val deltaM: Double?)

object TravelStats {
    /** Distance and time per travel mode inside [range], with the same span of the previous period. */
    fun byMode(trips: List<TripInfo>, cur: Pair<Long, Long>, prev: Pair<Long, Long>, matched: Matched): List<ModeTotal> {
        fun share(t: TripInfo, r: Pair<Long, Long>): Double {
            val len = (t.endMs - t.startMs).coerceAtLeast(1)
            val o = (minOf(t.endMs, r.second) - maxOf(t.startMs, r.first)).coerceAtLeast(0)
            return o.toDouble() / len
        }
        return TravelMode.entries.map { m ->
            val mine = trips.filter { it.mode == m }
            val inCur = mine.map { it to share(it, cur) }.filter { it.second > 0 }
            ModeTotal(
                mode = m,
                distanceM = inCur.sumOf { (t, f) -> t.distanceM * f },
                ms = inCur.sumOf { (t, f) -> ((t.endMs - t.startMs) * f).toLong() },
                trips = inCur.size,
                previousDistanceM = mine.sumOf { it.distanceM * share(it, prev) },
                deltaM = matched.changeM(mine),
            )
        }.filter { it.distanceM > 0 || it.previousDistanceM > 0 }.sortedByDescending { it.distanceM }
    }
}

enum class GoalKind { TIME, VISITS, DISTANCE }

/**
 * A weekly target. TIME and VISITS use [categoryId] (and everything under it); DISTANCE uses [mode].
 * [atMost] turns it into a limit ("at most 10h of driving") instead of a target.
 */
data class Goal(
    val id: Long,
    val kind: GoalKind,
    val target: Double,
    val categoryId: Long? = null,
    val mode: TravelMode? = null,
    val atMost: Boolean = false,
)

data class GoalProgress(val goal: Goal, val value: Double) {
    val fraction: Double get() = if (goal.target <= 0) 1.0 else (value / goal.target).coerceIn(0.0, 1.0)
    val met: Boolean get() = if (goal.atMost) value <= goal.target else value >= goal.target
}

object Goals {
    /**
     * Progress inside [range] (start/end ms). Units: TIME hours, VISITS count, DISTANCE km. Time is
     * added up from [counted], which has the time you worked from home as Work, along with its [tree].
     */
    fun progress(goal: Goal, entries: List<TimeEntry>, trips: List<TripInfo>, tree: CategoryTree, range: Pair<Long, Long>, counted: List<TimeEntry> = entries): GoalProgress {
        fun overlap(s: Long, e: Long) = (minOf(e, range.second) - maxOf(s, range.first)).coerceAtLeast(0)
        val v = when (goal.kind) {
            GoalKind.TIME -> counted.filter { goal.categoryId != null && tree.isWithin(it.categoryId, goal.categoryId) }
                .sumOf { overlap(it.startMs, it.endMs) } / 3_600_000.0
            // A visit counts for the week it started in.
            GoalKind.VISITS -> entries.count {
                it.placeId != null && goal.categoryId != null && tree.isWithin(it.categoryId, goal.categoryId) &&
                    it.startMs >= range.first && it.startMs < range.second
            }.toDouble()
            GoalKind.DISTANCE -> trips.filter { goal.mode == null || it.mode == goal.mode }.sumOf { t ->
                val len = (t.endMs - t.startMs).coerceAtLeast(1)
                t.distanceM * overlap(t.startMs, t.endMs) / len
            } / 1000.0
        }
        return GoalProgress(goal, v)
    }
}

/** The words of the Sunday-evening notification. */
object WeeklySummary {
    /**
     * The Monday of the week to sum up now, or null when it isn't time: from Sunday 6 pm, or on Monday
     * and Tuesday when the phone was off or asleep then. [sentWeek] is the last one sent, as its Monday.
     */
    fun due(now: LocalDateTime, sentWeek: String?): LocalDate? {
        val monday = now.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val week = when (now.dayOfWeek) {
            DayOfWeek.SUNDAY -> monday.takeIf { now.hour >= 18 }
            DayOfWeek.MONDAY, DayOfWeek.TUESDAY -> monday.minusWeeks(1)
            else -> null
        }
        return week?.takeIf { sentWeek == null || it > LocalDate.parse(sentWeek) }
    }

    fun text(totals: List<CategoryTotal>, goals: List<Pair<String, GoalProgress>>, distanceKm: Double, fmt: (Long) -> String): Pair<String, String> {
        val top = totals.filter { it.ms > 0 }.sortedByDescending { it.ms }
        val change = totals.mapNotNull { t -> t.deltaMs?.let { t.category.name to it } }.maxByOrNull { kotlin.math.abs(it.second) }
            ?.takeIf { kotlin.math.abs(it.second) >= 30 * 60_000L }
        val title = top.firstOrNull { it.category.id != CategoryTree.DEFAULTS.first().id }?.let { "Your week: ${fmt(it.ms)} at ${it.category.name}" }
            ?: "Your week in LifeData"
        val lines = buildList {
            change?.let { (name, ms) -> add("$name ${if (ms > 0) "up" else "down"} ${fmt(kotlin.math.abs(ms))} on the week before.") }
            if (goals.isNotEmpty()) add("Goals met: ${goals.count { it.second.met }} of ${goals.size}.")
            if (distanceKm >= 1) add("Travelled %.0f km.".format(distanceKm))
        }
        return title to lines.joinToString(" ").ifBlank { "Tap to see where your time went." }
    }
}
