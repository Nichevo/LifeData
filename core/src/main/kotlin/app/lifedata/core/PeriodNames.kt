package app.lifedata.core

import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** Any run of days: "1 to 26 December 2026", "28 November to 3 December 2026", "5 December 2026" */
fun PeriodRange.words(): String {
    val last = endExclusive.minusDays(1)
    fun fmt(d: java.time.LocalDate, p: String) = d.format(DateTimeFormatter.ofPattern(p))
    return when {
        last <= start -> fmt(start, "d MMMM yyyy")
        start.year != last.year -> fmt(start, "d MMMM yyyy") + " to " + fmt(last, "d MMMM yyyy")
        start.month != last.month -> fmt(start, "d MMMM") + " to " + fmt(last, "d MMMM yyyy")
        else -> "${start.dayOfMonth} to " + fmt(last, "d MMMM yyyy")
    }
}

/** What to call a day, week, month or year on screen, whichever one is being looked at. */
class PeriodNames(val period: Period, private val range: PeriodRange, private val current: PeriodRange) {
    private fun fmt(pattern: String) = range.start.format(DateTimeFormatter.ofPattern(pattern))
    private val word = period.name.lowercase()
    val isCurrent = range.start == current.start
    private val before = range.start.minusDays(1)

    /** "November 2026", "14 to 20 December 2026", "2026" */
    val title: String = when (period) {
        Period.DAY -> fmt("EEEE d MMMM yyyy")
        Period.MONTH -> fmt("MMMM yyyy")
        Period.YEAR -> fmt("yyyy")
        Period.WEEK -> {
            val last = range.endExclusive.minusDays(1)
            val from = if (last.year != range.start.year) fmt("d MMM yyyy") else if (last.month != range.start.month) fmt("d MMM") else fmt("d")
            "$from to " + last.format(DateTimeFormatter.ofPattern(if (last.month == range.start.month) "d MMMM yyyy" else "d MMM yyyy"))
        }
    }

    /** "This month", "Last month", "3 months ago" */
    val ago: String = when (val n = when (period) {
        Period.DAY -> ChronoUnit.DAYS; Period.WEEK -> ChronoUnit.WEEKS; Period.MONTH -> ChronoUnit.MONTHS; Period.YEAR -> ChronoUnit.YEARS
    }.between(range.start, current.start)) {
        0L -> if (period == Period.DAY) "Today" else "This $word"
        1L -> if (period == Period.DAY) "Yesterday" else "Last $word"
        else -> "$n ${word}s ago"
    }

    /** For the end of a sentence: "today", "this month", "in November 2026", "in the week of 14 December" */
    val during: String = when {
        isCurrent -> if (period == Period.DAY) "today" else "this $word"
        period == Period.DAY -> "on " + fmt("d MMMM")
        period == Period.WEEK -> "in the week of " + fmt("d MMMM")
        else -> "in $title"
    }

    /** What the changes are measured against: "the same point last month", "the same days of October" */
    val comparedWith: String = when {
        isCurrent -> "the same point " + if (period == Period.DAY) "yesterday" else "last $word"
        period == Period.DAY -> "the day before"
        period == Period.WEEK -> "the week before"
        period == Period.MONTH -> "the same days of " + before.format(DateTimeFormatter.ofPattern("MMMM"))
        else -> "the same days of ${before.year}"
    }

    /** "last month", "October" */
    val previous: String = when {
        isCurrent -> if (period == Period.DAY) "yesterday" else "last $word"
        period == Period.MONTH || period == Period.YEAR -> comparedWith.removePrefix("the same days of ")
        else -> comparedWith
    }

    /** A short label for the end of a chart: "Nov 26", "14 Dec", "2026" */
    val short: String = when (period) { Period.YEAR -> fmt("yyyy"); Period.MONTH -> fmt("MMM yy"); else -> fmt("d MMM") }
}
