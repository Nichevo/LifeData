package app.lifedata.core

import java.time.LocalDate

/** How much of one day was recorded. */
data class DayRecorded(val date: LocalDate, val wholeMs: Long, val missedMs: Long) {
    val fraction: Double get() = if (wholeMs <= 0) 1.0 else 1 - missedMs.toDouble() / wholeMs
}

/** How well recording has gone, day by day. */
object Recorded {
    /** The [count] days up to today, oldest first, less the time in [missed]. Days from before recording began ([firstMs]) are left out. */
    fun byDay(missed: List<Span>, days: LocalDays, count: Int, firstMs: Long, now: Long): List<DayRecorded> {
        val today = days.date(now)
        return (count - 1 downTo 0).mapNotNull { back ->
            val d = today.minusDays(back.toLong())
            val day = Span(maxOf(days.startOf(d), firstMs), minOf(days.startOf(d.plusDays(1)), now))
            if (day.ms <= 0) null else DayRecorded(d, day.ms, missed.sumOf { clip(it, day) })
        }
    }

    /** Time per day, for the same days. */
    fun perDay(spans: List<Span>, days: LocalDays, dates: List<LocalDate>): List<Long> =
        Spans.union(spans).let { all -> dates.map { d -> Span(days.startOf(d), days.startOf(d.plusDays(1))).let { day -> all.sumOf { clip(it, day) } } } }

    /**
     * Roughly how long GPS was on, from the times of the fixes it left. While you move one comes every
     * 15 seconds or so, and while you're still minutes apart, so only close ones count.
     */
    fun gpsFrom(fixes: List<Long>): List<Span> =
        Spans.union(fixes.zipWithNext().filter { (a, b) -> b - a in 1..CLOSE_MS }.map { (a, b) -> Span(a, b) })

    private const val CLOSE_MS = 150_000L

    private fun clip(s: Span, to: Span) = (minOf(s.endMs, to.endMs) - maxOf(s.startMs, to.startMs)).coerceAtLeast(0)
}
