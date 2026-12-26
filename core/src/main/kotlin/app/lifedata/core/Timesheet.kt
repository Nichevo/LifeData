package app.lifedata.core

import java.time.LocalDate
import java.time.LocalTime

/** One day at a place. Everything is in minutes, and already rounded, so the figures always add up. */
data class TimesheetDay(
    val date: LocalDate, val inAt: LocalTime, /** Null while you're still there. */ val outAt: LocalTime?,
    /** In the zone you've drawn, or null when there was nothing left to tell from. */ val deskMin: Int?,
    val offSiteMin: Int, val totalMin: Int, /** Worked from home, which is in [totalMin] too. */ val homeMin: Int = 0,
) {
    /** On site, but not at the desk. */
    val awayMin: Int? get() = deskMin?.let { siteMin - it }
    val siteMin: Int get() = totalMin - homeMin
    /** In and out are when you started and finished at home, because you weren't on site at all. */
    val onlyHome: Boolean get() = homeMin > 0 && siteMin == 0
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

    /** Adds the time worked from home to the days in [rows], and the days that were all from home. */
    fun withHome(rows: List<TimesheetDay>, home: Map<LocalDate, List<Span>>, range: PeriodRange, days: LocalDays, stepMin: Int = 1, now: Long? = null): List<TimesheetDay> {
        val step = stepMin * 60_000L
        fun round(ms: Long) = ((ms + step / 2) / step).toInt() * stepMin
        fun clock(ms: Long): LocalTime = HomeWork.time(round(days.at(ms).toLocalTime().toSecondOfDay() * 1000L))
        val byDate = rows.associateBy { it.date }
        return (byDate.keys + home.keys.filter { it >= range.start && it < range.endExclusive }).sorted().mapNotNull { d ->
            val spans = home[d]; val row = byDate[d]
            val min = spans?.sumOf { it.ms }?.let(::round) ?: 0
            if (spans == null || min == 0) return@mapNotNull row
            val from = clock(spans.first().startMs); val to = clock(spans.last().endMs).takeUnless { now != null && spans.last().endMs >= now }
            if (row == null) TimesheetDay(d, from, to, null, 0, min, min)
            else row.copy(inAt = minOf(row.inAt, from), outAt = if (row.outAt == null || to == null) null else maxOf(row.outAt, to), totalMin = row.totalMin + min, homeMin = min)
        }
    }

    /** "8:05" */
    fun hours(min: Int): String = "%d:%02d".format(min / 60, min % 60)

    /** [desk] is the name of the zone, or null when there isn't one. */
    fun csv(rows: List<TimesheetDay>, desk: String?): String = buildString {
        val home = rows.any { it.homeMin > 0 }
        appendLine((listOf("date", "day", "in", "out") + (if (desk != null) listOf(cell(desk), "elsewhere on site") else emptyList()) + "off site" + (if (home) listOf("from home") else emptyList()) + "total").joinToString(","))
        for (r in rows) appendLine(buildList {
            add(r.date.toString()); add(r.date.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }); add(r.inAt.toString()); add(r.outAt?.toString().orEmpty())
            if (desk != null) { add(r.deskMin?.let(::hours).orEmpty()); add(r.awayMin?.let(::hours).orEmpty()) }
            add(hours(r.offSiteMin)); if (home) add(hours(r.homeMin)); add(hours(r.totalMin))
        }.joinToString(","))
    }

    private fun cell(s: String) = if (s.any { it in ",\"\n" }) "\"" + s.replace("\"", "\"\"") + "\"" else s
}
