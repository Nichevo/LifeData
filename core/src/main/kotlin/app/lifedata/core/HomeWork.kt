package app.lifedata.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/** The hours you usually work, in minutes from midnight. They're filled in for a day you say you worked from home. */
data class WorkHours(val startMin: Int = 8 * 60 + 30, val endMin: Int = 17 * 60, val days: Set<DayOfWeek> = WEEKDAYS) {
    companion object { val WEEKDAYS: Set<DayOfWeek> = (1..5).map(DayOfWeek::of).toSet() }
}

/** A day you worked from home, and between which times. Only the time you were at home and awake in them counts. */
data class HomeWorkDay(val date: LocalDate, val startMin: Int, val endMin: Int)

/** Counts the hours you work from home as Work instead of Home. Where you were stays as it was. */
object HomeWork {
    /** Not a group you can file places in, so it's never saved, and no saved group can have the same id. */
    const val ID = -2L
    val NODE = CategoryNode(ID, "From home", CategoryTree.WORK_ID, 0xFFF0B07E)
    /** Less time than this at home in your work hours is more likely getting ready, or an early finish. */
    const val MIN_MS = 3_600_000L

    /** [tree] with From home inside Work. */
    fun tree(tree: CategoryTree): CategoryTree = CategoryTree(tree.byId.values + NODE)

    /** When you were working from home, if you were at home. Time [asleep] isn't work. */
    fun spans(worked: List<HomeWorkDay>, days: LocalDays, asleep: List<Asleep> = emptyList()): List<Span> {
        if (worked.isEmpty()) return emptyList()
        val hours = Spans.union(worked.map { span(it.date, it.startMin, it.endMin, days) })
        val sleeps = Spans.union(asleep.map { Span(it.startMs, it.endMs) })
        return if (sleeps.isEmpty()) hours else hours.flatMap { h -> Spans.subtract(h, sleeps, 0) }
    }

    /** [entries] with the time at home in [spans] counted as From home. Visits come back in pieces: see [Sleep.split]. */
    fun split(entries: List<TimeEntry>, spans: List<Span>, tree: CategoryTree): List<TimeEntry> = entries.carve(spans, tree, ID)

    /** The time you worked from home, day by day. [counted] is what [split] gives. */
    fun byDay(counted: List<TimeEntry>, days: LocalDays): Map<LocalDate, List<Span>> =
        counted.filter { it.categoryId == ID && it.endMs > it.startMs }.map { Span(it.startMs, it.endMs) }.groupBy { days.date(it.startMs) }.mapValues { Spans.union(it.value) }

    /** A day that could be one you worked from home. [day] has the hours to fill in, and [homeMs] is how much of them you were at home for. */
    data class Suggestion(val day: HomeWorkDay, val homeMs: Long, /** Time at work, inside your usual hours. */ val workMs: Long)

    /**
     * What to fill in for [date], or null if you weren't at home for long enough in your work hours.
     * When you were at the office first, it's from when you got home: the time before you set out
     * only counts when it was an hour or more.
     */
    fun suggest(entries: List<TimeEntry>, asleep: List<Asleep>, hours: WorkHours, date: LocalDate, days: LocalDays, tree: CategoryTree): Suggestion? {
        val usual = span(date, hours.startMin, hours.endMin, days)
        val near = entries.filter { it.placeId != null && it.endMs > usual.startMs && it.startMs < usual.endMs }
        val awake = spans(listOf(HomeWorkDay(date, hours.startMin, hours.endMin)), days, asleep)
        val home = Spans.union(near.filter { tree.isWithin(it.categoryId, CategoryTree.HOME_ID) }.flatMap { e -> awake.map { Span(maxOf(e.startMs, it.startMs), minOf(e.endMs, it.endMs)) } })
        val office = Spans.union(near.filter { tree.isWithin(it.categoryId, CategoryTree.WORK_ID) }.map { Span(maxOf(it.startMs, usual.startMs), minOf(it.endMs, usual.endMs)) })
        val went = office.firstOrNull()?.startMs
        val early = went != null && home.filter { it.startMs < went }.sumOf { it.ms } < MIN_MS
        val counted = if (early) home.filter { it.startMs >= went!! } else home
        val ms = counted.sumOf { it.ms }
        if (ms < MIN_MS) return null
        return Suggestion(HomeWorkDay(date, if (early) minuteOf(counted.first().startMs, days) else hours.startMin, hours.endMin), ms, office.sumOf { it.ms })
    }

    /** The days before [today] that could be ones you worked from home and that you haven't [answered] for, latest first. */
    fun unanswered(entries: List<TimeEntry>, asleep: List<Asleep>, hours: WorkHours, answered: Set<LocalDate>, today: LocalDate, days: LocalDays, tree: CategoryTree): List<Suggestion> {
        val byDay = HashMap<LocalDate, MutableList<TimeEntry>>()
        for (e in entries) {
            if (e.placeId == null || e.endMs <= e.startMs) continue
            var d = days.date(e.startMs); val last = days.date(e.endMs - 1)
            while (d <= last) { byDay.getOrPut(d) { mutableListOf() } += e; d = d.plusDays(1) }
        }
        val nights = asleep.groupBy { days.date(it.startMs) }
        return byDay.keys.filter { it < today && it.dayOfWeek in hours.days && it !in answered }.sortedDescending()
            .mapNotNull { d -> suggest(byDay.getValue(d), nights[d].orEmpty() + nights[d.minusDays(1)].orEmpty(), hours, d, days, tree) }
    }

    /** What you've already said about today. */
    data class Said(val worked: Boolean, val atMs: Long)

    /** A question to ask now. [again] is the one for when you've come home from work with hours still to go. */
    data class Question(val day: HomeWorkDay, val again: Boolean)

    /**
     * Whether to ask, now that you're at home. Once in the morning, and once more when you've been at
     * work since and come home with an hour or more to go, unless you've already said yes.
     */
    fun question(entries: List<TimeEntry>, hours: WorkHours, said: Said?, now: Long, days: LocalDays, tree: CategoryTree): Question? {
        val date = days.date(now); val usual = span(date, hours.startMin, hours.endMin, days)
        if (date.dayOfWeek !in hours.days || said?.worked == true || now < usual.startMs + SETTLE_MS || usual.endMs - now < MIN_MS) return null
        val today = entries.filter { it.endMs > days.startOf(date) && it.startMs <= now }.sortedBy { it.startMs }
        val here = today.lastOrNull() ?: return null
        if (here.placeId == null || !tree.isWithin(here.categoryId, CategoryTree.HOME_ID)) return null
        val office = today.lastOrNull { it.placeId != null && tree.isWithin(it.categoryId, CategoryTree.WORK_ID) && it.endMs > usual.startMs }
        if (office != null) {
            if (said != null && said.atMs >= office.endMs) return null
            val back = today.first { it.startMs >= office.startMs && it.placeId != null && tree.isWithin(it.categoryId, CategoryTree.HOME_ID) }
            return Question(HomeWorkDay(date, minuteOf(maxOf(back.startMs, usual.startMs), days), hours.endMin), true)
        }
        return if (said == null) Question(HomeWorkDay(date, hours.startMin, hours.endMin), false) else null
    }

    /** Asked this long after you usually start, so that a slow morning before leaving for work doesn't set it off. */
    const val SETTLE_MS = 15 * 60_000L

    fun span(date: LocalDate, startMin: Int, endMin: Int, days: LocalDays): Span =
        Span(days.at(date, time(startMin)), if (endMin >= 24 * 60) days.startOf(date.plusDays(1)) else days.at(date, time(endMin)))
    fun time(min: Int): LocalTime = LocalTime.of(min / 60 % 24, min % 60)
    private fun minuteOf(ms: Long, days: LocalDays) = days.at(ms).toLocalTime().let { it.hour * 60 + it.minute }
}

/**
 * Cuts [taken], which must be in order and apart, out of the time at home and counts it as [into].
 * A visit comes back in pieces that add up to the same time.
 */
internal fun List<TimeEntry>.carve(taken: List<Span>, tree: CategoryTree, into: Long): List<TimeEntry> {
    if (taken.isEmpty()) return this
    val home = tree.byId.keys.filterTo(HashSet()) { tree.isWithin(it, CategoryTree.HOME_ID) }
    return flatMap { e ->
        if (e.placeId == null || e.categoryId !in home) return@flatMap listOf(e)
        // The first one that ends after this begins.
        var i = taken.binarySearch { if (it.endMs <= e.startMs) -1 else 1 }.let { -it - 1 }
        if (i >= taken.size || taken[i].startMs >= e.endMs) return@flatMap listOf(e)
        val out = mutableListOf<TimeEntry>()
        var at = e.startMs
        while (i < taken.size && taken[i].startMs < e.endMs) {
            val from = maxOf(taken[i].startMs, at); val to = minOf(taken[i].endMs, e.endMs)
            if (from > at) out += e.copy(startMs = at, endMs = from)
            if (to > from) out += e.copy(startMs = from, endMs = to, categoryId = into)
            at = maxOf(at, to); i++
        }
        if (e.endMs > at) out += e.copy(startMs = at)
        out
    }
}
