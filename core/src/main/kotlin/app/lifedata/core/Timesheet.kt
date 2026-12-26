package app.lifedata.core

import java.time.LocalDate
import java.time.LocalTime

/** One day at a place. Everything is in minutes, and already rounded, so the figures always add up. */
data class TimesheetDay(
    val date: LocalDate, val inAt: LocalTime, /** Null while you're still there. */ val outAt: LocalTime?,
    /** In the zone you've drawn, or null when there was nothing left to tell from. */ val deskMin: Int?,
    val offSiteMin: Int, val totalMin: Int,
) {
    /** On site, but not at the desk. */
    val awayMin: Int? get() = deskMin?.let { totalMin - it }
}

/** In, out and the time between for each day at a place. */
object Timesheet {
    /** A stay there, with the time in the desk zone when that's known. */
    data class Stay(val span: Span, val deskMs: (Span) -> Long?)

    /**
     * [leaveOut] leaves time off site, such as lunch in town, out of the total. In, out, desk and time
     * off site are each rounded to [stepMin] minutes and the rest is worked out from those. A stay past
     * midnight is cut there. [now] is only given while you're there.
     */
    fun of(stays: List<Stay>, range: PeriodRange, days: LocalDays, leaveOut: Boolean, stepMin: Int = 1, now: Long? = null): List<TimesheetDay> =
        generateSequence(range.start) { it.plusDays(1) }.takeWhile { it < range.endExclusive }.mapNotNull { d ->
            val day = Span(days.startOf(d), days.startOf(d.plusDays(1)))
            val here = stays.mapNotNull { s -> Span(maxOf(s.span.startMs, day.startMs), minOf(s.span.endMs, day.endMs)).takeIf { it.ms >= 60_000 }?.let { it to s } }.sortedBy { it.first.startMs }
            if (here.isEmpty()) return@mapNotNull null
            val step = stepMin * 60_000L
            fun round(ms: Long) = ((ms + step / 2) / step).toInt() * stepMin
            val spans = Spans.union(here.map { it.first })
            // On the clock, not since midnight, which differ on the day the clocks change.
            fun clock(ms: Long) = if (ms >= day.endMs) 24 * 60 else round(days.at(ms).toLocalTime().toSecondOfDay() * 1000L)
            val arrived = clock(spans.first().startMs); val left = spans.last().endMs
            val skew = (left - spans.first().startMs) / 60_000 - ((if (left >= day.endMs) 86_400L else days.at(left).toLocalTime().toSecondOfDay().toLong()) - days.at(spans.first().startMs).toLocalTime().toSecondOfDay()) / 60
            val out = clock(left)
            val off = round(spans.zipWithNext().sumOf { (a, b) -> b.startMs - a.endMs })
            val whole = (out - arrived + Math.round(skew / 60.0) * 60).toInt().coerceAtLeast(0)
            val total = if (leaveOut) (whole - off).coerceAtLeast(0) else whole
            val desk = here.map { (span, s) -> s.deskMs(span) }.takeIf { l -> l.any { it != null } }?.sumOf { it ?: 0 }?.let { round(it).coerceAtMost(total) }
            fun time(min: Int) = LocalTime.of(min / 60 % 24, min % 60)
            TimesheetDay(d, time(arrived), time(out).takeUnless { now != null && left >= now }, desk, off, total)
        }.toList()

    /** "8:05" */
    fun hours(min: Int): String = "%d:%02d".format(min / 60, min % 60)

    /** [desk] is the name of the zone, or null when there isn't one. */
    fun csv(rows: List<TimesheetDay>, desk: String?): String = buildString {
        appendLine((listOf("date", "day", "in", "out") + (if (desk != null) listOf(cell(desk), "elsewhere on site") else emptyList()) + listOf("off site", "total")).joinToString(","))
        for (r in rows) appendLine(buildList {
            add(r.date.toString()); add(r.date.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }); add(r.inAt.toString()); add(r.outAt?.toString().orEmpty())
            if (desk != null) { add(r.deskMin?.let(::hours).orEmpty()); add(r.awayMin?.let(::hours).orEmpty()) }
            add(hours(r.offSiteMin)); add(hours(r.totalMin))
        }.joinToString(","))
    }

    private fun cell(s: String) = if (s.any { it in ",\"\n" }) "\"" + s.replace("\"", "\"\"") + "\"" else s
}
