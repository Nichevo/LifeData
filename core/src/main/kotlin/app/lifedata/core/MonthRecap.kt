package app.lifedata.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.math.abs

data class RecapPlace(val placeId: Long, val ms: Long, val visits: Int, /** Days you were there on. */ val days: Int)

/** One month, looked back on. */
data class MonthRecap(
    val month: YearMonth,
    val places: Int,
    /** Places you'd never been to before, the ones you spent longest at first. */
    val newPlaces: List<Long>,
    val travelledM: Double, val footM: Double,
    /** What changed most since the month before, over the hours recorded in both, biggest change first. Empty if there were none. */
    val changes: List<CategoryTotal>,
    val top: List<RecapPlace>,
    val longest: TripInfo?,
) {
    companion object {
        private const val WORTH_SAYING_MS = 3_600_000L

        /** Null when nothing was recorded in [month]. What changed is added up from [counted], which has the time you worked from home as Work. */
        fun of(month: YearMonth, entries: List<TimeEntry>, trips: List<TripInfo>, rollups: Rollups, now: Long, counted: List<TimeEntry> = entries): MonthRecap? {
            val days = rollups.days
            val r = rollups.rangeContaining(month.atDay(1), Period.MONTH)
            val from = r.startMs(days); val to = minOf(r.endMs(days), now)
            val mine = entries.filter { it.endMs > from && it.startMs < to }
            if (mine.isEmpty()) return null
            val before = rollups.previous(r, Period.MONTH).startMs(days)
            val visits = mine.filter { it.placeId != null }.groupBy { it.placeId!! }
            val places = visits.map { (id, v) ->
                RecapPlace(id, v.sumOf { minOf(it.endMs, to) - maxOf(it.startMs, from) }, v.size,
                    v.flatMap { e -> generateSequence(days.date(maxOf(e.startMs, from))) { it.plusDays(1) }.takeWhile { days.startOf(it) < minOf(e.endMs, to) } }.distinct().size)
            }.sortedByDescending { it.ms }
            val known = entries.mapNotNullTo(HashSet()) { e -> e.placeId.takeIf { e.startMs < from } }
            val moved = trips.filter { it.startMs in from until to }
            return MonthRecap(
                month, places.size, places.map { it.placeId }.filter { it !in known },
                moved.sumOf { it.distanceM }, moved.filter { it.mode == TravelMode.WALKING || it.mode == TravelMode.RUNNING }.sumOf { it.distanceM },
                if (entries.none { it.endMs > before && it.startMs < from }) emptyList()
                else rollups.totals(counted, month.atDay(1), Period.MONTH, upToMs = now).filter { abs(it.deltaMs ?: 0) >= WORTH_SAYING_MS }.sortedByDescending { abs(it.deltaMs ?: 0) }.take(4),
                places.take(5), moved.maxByOrNull { it.distanceM }?.takeIf { it.distanceM >= 1000 },
            )
        }

        /**
         * The month to look back on now, or null when it isn't time: from 9 am on the 1st, or up to the
         * 5th when the phone was off then. [sent] is the last one sent, such as "2026-11".
         */
        fun due(now: LocalDateTime, sent: String?): YearMonth? =
            YearMonth.from(now).minusMonths(1).takeIf { (now.dayOfMonth in 2..5 || now.dayOfMonth == 1 && now.hour >= 9) && (sent == null || it > YearMonth.parse(sent)) }
    }
}
