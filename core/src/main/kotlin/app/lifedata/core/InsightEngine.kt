package app.lifedata.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.sqrt

// ---- Results ---------------------------------------------------------------------------------

data class PlaceCount(val placeId: Long, val name: String, val visits: Int, val ms: Long, val previousVisits: Int = 0)
data class CategoryShift(val categoryId: Long, val name: String, val ms: Long, /** Over the hours recorded in both months. */ val changeMs: Long, val perDayChangeMs: Long)
data class MonthChanges(val month: YearMonth, val newRegulars: List<PlaceCount>, val dropped: List<PlaceCount>, val shifts: List<CategoryShift>)
data class UnusualDay(val date: LocalDate, val awayMs: Long, val usualAwayMs: Long, val newPlaces: List<String>)
data class Records(
    val longestAwayMs: Long, val longestAwayStart: Long?, val longestAwayWhere: String?,
    val mostPlacesInDay: Int, val mostPlacesDate: LocalDate?,
    val streakWeeks: Int, val streakCategory: String?,
    val longestVisitMs: Long, val longestVisitPlace: String?,
)
data class OnThisDay(val yearsAgo: Int, val date: LocalDate, val lines: List<String>)
data class Share(val name: String, val visits: Int, val fraction: Double)
data class PlaceShare(val categoryName: String, val shares: List<Share>)
data class UsualTimes(val leaveHome: LocalTime?, val arriveWork: LocalTime?, val leaveWork: LocalTime?, val leaveWorkFriday: LocalTime?, val homeBy: LocalTime?, val spreadMin: Int?)
data class Commute(val avgMs: Long, val byWeekday: Map<DayOfWeek, Long>, val earlySavesMs: Long?, val trips: Int)
data class WeekSplit(val weekdayAwayMs: Long, val weekendAwayMs: Long, val placesPerWeekendDay: Double)
data class Routine(
    /** [weekday 0..6][hour 0..23] -> top-level category most often there, or null. */
    val grid: List<List<Long?>>,
    val usual: UsualTimes, val commute: Commute?, val split: WeekSplit, val weeks: Int,
    /** How many days of data this is based on; the routine fills in as this grows. */
    val daysOfData: Int = weeks * 7,
)
data class YearReview(
    val year: Int, val places: Int, val newPlaces: Int, val towns: Int,
    val topByTime: List<PlaceCount>, val topByVisits: List<PlaceCount>,
    val awayByMonth: List<Long>, val busiestMonth: Int?,
    val firstPlace: String?, val firstPlaceDate: LocalDate?, val newFavourite: String?, val newFavouriteSince: LocalDate?,
)
data class Answer(val headline: String, val detail: String, val series: List<Pair<String, Double>> = emptyList(), val understood: String = "")

/**
 * Works out the Insights screens from visits and trips. Everything is local and pure, so it is
 * tested on the computer and the phone just shows the results.
 */
class InsightEngine(
    entries: List<TimeEntry>,
    private val placeNames: Map<Long, String>,
    private val placeTowns: Map<Long, String?>,
    private val tree: CategoryTree,
    private val days: LocalDays,
    private val now: Long,
    /** Whole journeys, door to door, for the commute. Without them each trip is taken as one. */
    journeys: List<Span>? = null,
    /** [entries] with the time you worked from home as Work, for time by group. Then [tree] has From home in it too. */
    counted: List<TimeEntry> = entries,
) {
    private val counted = counted.sortedBy { it.startMs }
    private val fromHome = this.counted.filter { it.categoryId == HomeWork.ID }
    val visits = entries.filter { it.placeId != null }.sortedBy { it.startMs }
    val trips = entries.filter { it.placeId == null }.sortedBy { it.startMs }
    private val journeys = journeys ?: trips.map { Span(it.startMs, it.endMs) }
    private fun name(id: Long) = placeNames[id] ?: "a place"
    private fun date(ms: Long) = days.date(ms)
    private fun zdt(ms: Long): ZonedDateTime = days.at(ms)
    private fun start(d: LocalDate) = days.startOf(d)
    private fun clip(e: TimeEntry, s: Long, t: Long) = (minOf(e.endMs, t) - maxOf(e.startMs, s)).coerceAtLeast(0)
    private fun isHome(e: TimeEntry) = tree.isWithin(e.categoryId, HOME)
    private fun isWork(e: TimeEntry) = tree.isWithin(e.categoryId, WORK)
    private fun topLevel(id: Long) = tree.path(id).firstOrNull()?.id ?: id

    /** Time not at home within [s, t). */
    private fun awayMs(s: Long, t: Long): Long {
        val end = minOf(t, now)
        if (end <= s) return 0
        val home = visits.filter { isHome(it) }.sumOf { clip(it, s, end) }
        val recorded = (visits + trips).sumOf { clip(it, s, end) }
        // Unrecorded time is counted as home only if nothing else was recorded around it.
        return (recorded - home).coerceAtLeast(0)
    }

    // ---- What changed ---------------------------------------------------------------------------

    fun monthChanges(month: YearMonth): MonthChanges {
        val s = start(month.atDay(1)); val t = start(month.plusMonths(1).atDay(1))
        val ps = start(month.minusMonths(1).atDay(1)); val back3 = start(month.minusMonths(3).atDay(1))
        fun countIn(a: Long, b: Long) = visits.filter { it.startMs in a until b }.groupBy { it.placeId!! }
        val cur = countIn(s, t); val prev = countIn(ps, s); val before = countIn(back3, s)
        val newRegulars = cur.filter { (id, v) -> v.size >= 3 && (before[id]?.size ?: 0) <= 1 && !isHome(v[0]) && !isWork(v[0]) }
            .map { (id, v) -> PlaceCount(id, name(id), v.size, v.sumOf { it.endMs - it.startMs }) }.sortedByDescending { it.visits }
        val dropped = prev.filter { (id, v) -> v.size >= 4 && (cur[id]?.size ?: 0) == 0 && !isHome(v[0]) && !isWork(v[0]) }
            .map { (id, v) -> PlaceCount(id, name(id), 0, 0, v.size) }.sortedByDescending { it.previousVisits }
        val rollups = Rollups(tree, days)
        val matched = rollups.matched(counted, month.atDay(1), Period.MONTH, now)
        val shifts = rollups.totals(counted, month.atDay(1), Period.MONTH, upToMs = now, matched = matched).mapNotNull { c ->
            val change = c.deltaMs?.takeIf { abs(it) >= 2 * 3_600_000L && c.ms > 0 && c.previousMs > 0 } ?: return@mapNotNull null
            CategoryShift(c.category.id, c.category.name, c.ms, change, (change / matched.days).toLong())
        }.sortedByDescending { abs(it.changeMs) }.take(4)
        return MonthChanges(month, newRegulars.take(4), dropped.take(4), shifts)
    }

    // ---- Unusual days ---------------------------------------------------------------------------

    fun unusualDays(lastDays: Int = 7): List<UnusualDay> {
        val today = date(now)
        val firstVisit = visits.groupBy { it.placeId!! }.mapValues { (_, v) -> v.minOf { it.startMs } }
        return (1..lastDays).mapNotNull { back ->
            val d = today.minusDays(back.toLong())
            val away = awayMs(start(d), start(d.plusDays(1)))
            val same = (1..8).map { w -> d.minusWeeks(w.toLong()) }.map { awayMs(start(it), start(it.plusDays(1))) }.filter { it > 0 }
            if (same.size < 3) return@mapNotNull null
            val mean = same.average(); val sd = sqrt(same.map { (it - mean) * (it - mean) }.average())
            val newPlaces = visits.filter { it.startMs in start(d) until start(d.plusDays(1)) && firstVisit[it.placeId] == it.startMs && it.endMs - it.startMs >= 20 * 60_000L }
                .map { name(it.placeId!!) }.distinct()
            val odd = abs(away - mean) >= 2 * 3_600_000L && abs(away - mean) >= 2 * sd
            if (odd || newPlaces.isNotEmpty()) UnusualDay(d, away, mean.toLong(), newPlaces) else null
        }
    }

    // ---- Records --------------------------------------------------------------------------------

    fun records(): Records {
        // Longest stretch with no time at home.
        // A long silence isn't being away, just not recording, so it ends the stretch.
        var bestGap = 0L; var gapStart: Long? = null; var gapEnd: Long? = null
        var awayFrom: Long? = null; var out = false; var seenTo = Long.MIN_VALUE
        fun close(to: Long) {
            awayFrom?.let { if (out && to - it > bestGap) { bestGap = to - it; gapStart = it; gapEnd = to } }
            awayFrom = null; out = false
        }
        if (visits.any { isHome(it) }) {
            for (e in (visits + trips).sortedBy { it.startMs }) {
                if (seenTo != Long.MIN_VALUE && e.startMs - seenTo > SILENCE_MS) close(seenTo)
                seenTo = maxOf(seenTo, e.endMs)
                if (isHome(e)) { close(e.startMs); awayFrom = seenTo } else { out = true; if (awayFrom == null) awayFrom = e.startMs }
            }
            close(seenTo)
        }
        val where = gapStart?.let { gs ->
            visits.filter { it.startMs >= gs && it.endMs <= gapEnd!! }.maxByOrNull { it.endMs - it.startMs }?.let { v ->
                placeTowns[v.placeId]?.takeIf { it.isNotBlank() } ?: name(v.placeId!!)
            }
        }
        val byDay = visits.groupBy { date(it.startMs) }.mapValues { (_, v) -> v.map { it.placeId }.distinct().size }
        val most = byDay.maxByOrNull { it.value }
        // Weekly streak: the non-home/work category visited every week for the most weeks up to now.
        val thisWeek = date(now).with(DayOfWeek.MONDAY)
        var bestStreak = 0; var bestCat: String? = null
        tree.byId.values.filter { it.id != HOME && it.id != WORK && it.id != CategoryTree.TRAVEL_ID && it.id != CategoryTree.OTHER_ID }.forEach { n ->
            val weeks = visits.filter { tree.isWithin(it.categoryId, n.id) }.map { date(it.startMs).with(DayOfWeek.MONDAY) }.toSet()
            var w = if (thisWeek in weeks) thisWeek else thisWeek.minusWeeks(1)
            var k = 0
            while (w in weeks) { k++; w = w.minusWeeks(1) }
            if (k > bestStreak) { bestStreak = k; bestCat = n.name }
        }
        val longest = visits.filter { !isHome(it) && !isWork(it) }.maxByOrNull { it.endMs - it.startMs }
        return Records(bestGap, gapStart, where, most?.value ?: 0, most?.key, bestStreak, bestCat,
            longest?.let { it.endMs - it.startMs } ?: 0, longest?.let { name(it.placeId!!) })
    }

    // ---- On this day ----------------------------------------------------------------------------

    fun onThisDay(today: LocalDate = date(now)): List<OnThisDay> {
        val firsts = visits.groupBy { it.placeId!! }.mapValues { (_, v) -> v.minOf { it.startMs } }
        return (1..15).mapNotNull { y ->
            val d = runCatching { today.minusYears(y.toLong()) }.getOrNull() ?: return@mapNotNull null
            val s = start(d); val t = start(d.plusDays(1))
            val day = visits.filter { clip(it, s, t) > 0 && !isHome(it) }
            if (day.isEmpty()) return@mapNotNull null
            val lines = mutableListOf<String>()
            day.filter { firsts[it.placeId] == it.startMs }.take(1).forEach { lines += "first visit to ${name(it.placeId!!)}" }
            day.sortedByDescending { clip(it, s, t) }.take(2).forEach { lines += "${fmtDur(clip(it, s, t))} at ${name(it.placeId!!)}" }
            OnThisDay(y, d, lines.distinct())
        }
    }

    // ---- Where you shop (or any group with several places) ---------------------------------------

    fun placeShare(days: Int = 90, preferCategory: Long? = 8): PlaceShare? {
        val since = now - days * 86_400_000L
        val recent = visits.filter { it.startMs >= since && !isHome(it) && !isWork(it) }
        fun shareFor(catId: Long): PlaceShare? {
            val inCat = recent.filter { it.categoryId == catId || tree.isWithin(it.categoryId, catId) }
            val byPlace = inCat.groupBy { it.placeId!! }
            if (byPlace.size < 2 || inCat.size < 5) return null
            val total = inCat.size.toDouble()
            val sorted = byPlace.map { (id, v) -> Share(name(id), v.size, v.size / total) }.sortedByDescending { it.visits }
            val top = sorted.take(3)
            val rest = sorted.drop(3)
            val shares = if (rest.isEmpty()) top else top + Share("Others", rest.sumOf { it.visits }, rest.sumOf { it.visits } / total)
            return PlaceShare(tree.byId[catId]?.name ?: "", shares)
        }
        preferCategory?.let { shareFor(it) }?.let { return it }
        return recent.map { it.categoryId }.distinct().mapNotNull { shareFor(it) }.maxByOrNull { s -> s.shares.sumOf { it.visits } }
    }

    // ---- Routine --------------------------------------------------------------------------------

    fun routine(weeks: Int = 8): Routine {
        val today = date(now)
        val from = start(today.minusWeeks(weeks.toLong()))
        val all = counted.filter { it.endMs > from }
        // Only count days we actually have data for, so the routine starts filling in from day one
        // instead of waiting for weeks of history.
        // Days that actually have something recorded (not just days since the first record).
        val observed = (visits + trips).filter { it.endMs > from }.flatMap { e ->
            generateSequence(date(maxOf(e.startMs, from))) { it.plusDays(1) }.takeWhile { !it.isAfter(date(e.endMs - 1)) && !it.isAfter(today) }.toList()
        }.distinct()
        // Time per (weekday, hour, top category).
        val tally = HashMap<Triple<Int, Int, Long>, Long>()
        for (e in all) {
            var t = maxOf(e.startMs, from)
            val cat = if (e.placeId == null) CategoryTree.TRAVEL_ID else topLevel(e.categoryId)
            while (t < e.endMs) {
                val z = zdt(t)
                val hourEnd = z.withMinute(0).withSecond(0).withNano(0).plusHours(1).toInstant().toEpochMilli()
                val seg = minOf(hourEnd, e.endMs) - t
                val key = Triple(z.dayOfWeek.value - 1, z.hour, cat)
                tally[key] = (tally[key] ?: 0) + seg
                t = hourEnd
            }
        }
        val grid = (0..6).map { d -> (0..23).map { h ->
            // Judge each hour only on the time actually recorded in it, so gaps in the data (days the
            // app wasn't running) don't hide a pattern: show the category that fills most of it.
            val cell = tally.filterKeys { it.first == d && it.second == h }
            val covered = cell.values.sum()
            cell.maxByOrNull { it.value }?.takeIf { covered >= 20 * 60_000L && it.value * 2 >= covered }?.key?.third
        } }

        val recent = visits.filter { it.startMs >= from }
        val weekdays = recent.filter { zdt(it.startMs).dayOfWeek.value <= 5 }
        fun median(times: List<LocalTime>) = times.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
        fun timeOf(ms: Long) = zdt(ms).toLocalTime().withSecond(0).withNano(0)
        val byDay = weekdays.groupBy { date(it.startMs) }
        // Leaving home belongs to the day you left, not the evening before when the stay began.
        // A stay that runs up to now hasn't been left yet.
        val leaves = visits.filter { isHome(it) && it.endMs >= from && it.endMs < now - 2 * 60_000L && timeOf(it.endMs).hour in 4..12 && zdt(it.endMs).dayOfWeek.value <= 5 }
            .groupBy { date(it.endMs) }.values.map { v -> timeOf(v.minOf { it.endMs }) }
        val arrive = byDay.values.mapNotNull { v -> v.filter { isWork(it) }.minByOrNull { it.startMs }?.let { timeOf(it.startMs) } }
        val leaveW = byDay.values.mapNotNull { v -> v.filter { isWork(it) }.maxByOrNull { it.endMs }?.let { date(it.endMs) to timeOf(it.endMs) } }
        val homeBy = byDay.values.mapNotNull { v -> v.filter { isHome(it) && timeOf(it.startMs).hour >= 15 }.minByOrNull { it.startMs }?.let { timeOf(it.startMs) } }
        val lwAll = median(leaveW.filter { it.first.dayOfWeek != DayOfWeek.FRIDAY }.map { it.second })
        val lwFri = median(leaveW.filter { it.first.dayOfWeek == DayOfWeek.FRIDAY }.map { it.second })
            ?.takeIf { lwAll == null || abs(it.toSecondOfDay() - lwAll.toSecondOfDay()) >= 30 * 60 }
        val leaveMed = median(leaves)
        val spread = leaveMed?.let { m -> leaves.map { abs(it.toSecondOfDay() - m.toSecondOfDay()) / 60 }.sorted().let { it[it.size / 2] } }
        val usual = UsualTimes(leaveMed, median(arrive), lwAll, lwFri, median(homeBy), spread)

        // Commute: journeys that start right after home and end right before work.
        val commutes = journeys.filter { it.startMs >= from }.mapNotNull { t ->
            val before = recent.lastOrNull { it.endMs <= t.startMs + 60_000 }
            val after = recent.firstOrNull { it.startMs >= t.endMs - 60_000 }
            if (before != null && after != null && isHome(before) && isWork(after) && t.startMs - before.endMs < 30 * 60_000L) t else null
        }
        val commute = if (commutes.isNotEmpty()) {
            val byWd = commutes.groupBy { zdt(it.startMs).dayOfWeek }.mapValues { (_, v) -> v.map { it.endMs - it.startMs }.average().toLong() }
            val medStart = commutes.map { zdt(it.startMs).toLocalTime().toSecondOfDay() }.sorted().let { it[it.size / 2] }
            val early = commutes.filter { zdt(it.startMs).toLocalTime().toSecondOfDay() <= medStart - 10 * 60 }
            val late = commutes.filter { zdt(it.startMs).toLocalTime().toSecondOfDay() > medStart }
            val saves = if (early.size >= 2 && late.size >= 2) (late.map { it.endMs - it.startMs }.average() - early.map { it.endMs - it.startMs }.average()).toLong().takeIf { it >= 3 * 60_000L } else null
            Commute(commutes.map { it.endMs - it.startMs }.average().toLong(), byWd, saves, commutes.size)
        } else null

        val days = (1..weeks * 7).map { today.minusDays(it.toLong()) }.filter { it in observed }.ifEmpty { listOf(today) }
        val (we, wd) = days.partition { it.dayOfWeek.value >= 6 }
        fun avgAway(ds: List<LocalDate>) = if (ds.isEmpty()) 0L else ds.map { awayMs(start(it), minOf(now, start(it.plusDays(1)))) }.average().toLong()
        val placesWe = we.map { d -> visits.filter { date(it.startMs) == d }.map { it.placeId }.distinct().size }.average()
        return Routine(grid, usual, commute, WeekSplit(avgAway(wd), avgAway(we), if (placesWe.isNaN()) 0.0 else placesWe), weeks, observed.size)
    }

    // ---- Year in review -------------------------------------------------------------------------

    fun year(y: Int): YearReview {
        val s = start(LocalDate.of(y, 1, 1)); val t = start(LocalDate.of(y + 1, 1, 1))
        val inYear = visits.filter { clip(it, s, t) > 0 }
        val firsts = visits.groupBy { it.placeId!! }.mapValues { (_, v) -> v.minOf { it.startMs } }
        val byPlace = inYear.groupBy { it.placeId!! }
        val counts = byPlace.map { (id, v) -> PlaceCount(id, name(id), v.size, v.sumOf { clip(it, s, t) }) }
        val newIds = byPlace.keys.filter { (firsts[it] ?: 0) >= s }
        val months = (1..12).map { m ->
            val ms = start(LocalDate.of(y, m, 1)); awayMs(ms, start(LocalDate.of(y, m, 1).plusMonths(1)))
        }
        val first = inYear.filter { !isHome(it) && !isWork(it) }.minByOrNull { it.startMs }
        val fav = counts.filter { it.placeId in newIds && byPlace[it.placeId]?.let { v -> !isHome(v[0]) && !isWork(v[0]) } == true }.maxByOrNull { it.visits }
        return YearReview(
            y, byPlace.size, newIds.size, byPlace.keys.mapNotNull { placeTowns[it]?.takeIf { t -> t.isNotBlank() } }.toSet().size,
            counts.sortedByDescending { it.ms }.take(5), counts.filter { c -> byPlace[c.placeId]?.let { !isHome(it[0]) } == true }.sortedByDescending { it.visits }.take(3),
            months, months.withIndex().maxByOrNull { it.value }?.takeIf { it.value > 0 }?.index?.plus(1),
            first?.let { name(it.placeId!!) }, first?.let { date(it.startMs) },
            fav?.name, fav?.let { date(firsts[it.placeId]!!) },
        )
    }

    // ---- Ask ------------------------------------------------------------------------------------

    fun ask(question: String): Answer {
        val q = " " + question.lowercase().replace(Regex("[?!.,]"), " ").replace(Regex("\\s+"), " ") + " "
        val today = date(now)
        val (pStart, pEnd, pName) = parsePeriod(q, today)
        val weekday = DayOfWeek.entries.firstOrNull { q.contains(" " + it.name.lowercase()) }

        // What is it about? The longest place or category name found in the question.
        val placeHit = placeNames.entries.filter { (_, n) -> n.length >= 3 && q.contains(" " + n.lowercase()) }.maxByOrNull { it.value.length }
        val catHit = tree.byId.values.filter { n -> q.contains(" " + n.name.lowercase()) || q.contains(" " + n.name.lowercase().trimEnd('s')) }.maxByOrNull { it.name.length }
        val synonyms = mapOf("gym" to 4L, "exercise" to 4L, "work" to WORK, "office" to WORK, "home" to HOME, "shop" to 5L, "shopping" to 5L, "supermarket" to 8L, "travel" to CategoryTree.TRAVEL_ID)
        val synHit = synonyms.entries.firstOrNull { q.contains(" ${it.key} ") || q.contains(" ${it.key}s ") }?.value?.let { tree.byId[it] }
        val cat = catHit ?: synHit

        val inPeriod = visits.filter { it.startMs in pStart until pEnd && (weekday == null || zdt(it.startMs).dayOfWeek == weekday) }
        val target: List<TimeEntry>; val what: String
        when {
            placeHit != null && (cat == null || placeHit.value.length >= cat.name.length) -> { target = inPeriod.filter { it.placeId == placeHit.key }; what = placeHit.value }
            cat != null -> { target = inPeriod.filter { tree.isWithin(it.categoryId, cat.id) }; what = cat.name }
            else -> { target = emptyList(); what = "" }
        }
        val understood = listOfNotNull(what.ifBlank { null }, pName, weekday?.let { "on " + it.name.lowercase().replaceFirstChar { c -> c.uppercase() } + "s" }).joinToString(", ")

        return when {
            cat?.id == HomeWork.ID && placeHit?.value.orEmpty().length < cat.name.length -> workedFromHome(pStart, pEnd, pName, weekday)
            q.contains("commute") -> {
                val r = routine(); val c = r.commute ?: return Answer("Not enough commutes yet", "I need at least three home-to-work trips in the last ${r.weeks} weeks.", understood = "commute")
                Answer("${fmtDur(c.avgMs)} on average", "From ${c.trips} home-to-work trips in the last ${r.weeks} weeks." +
                    (c.byWeekday.maxByOrNull { it.value }?.let { " Slowest on ${it.key.name.lowercase().replaceFirstChar { ch -> ch.uppercase() }}s (${fmtDur(it.value)})." } ?: ""),
                    c.byWeekday.toSortedMap().map { it.key.name.take(3).lowercase().replaceFirstChar { ch -> ch.uppercase() } to it.value / 60_000.0 }, "commute")
            }
            Regex(" where (do|did) i (go|spend)").containsMatchIn(q) -> {
                val top = inPeriod.filter { !isHome(it) && !isWork(it) }.groupBy { it.placeId!! }.map { (id, v) -> name(id) to v.size }.sortedByDescending { it.second }.take(5)
                if (top.isEmpty()) Answer("Nothing found", "No visits ${pName ?: "yet"}.", understood = understood)
                else Answer(top.first().first, "Your most visited places ${listOfNotNull(pName, weekday?.let { "on " + it.name.lowercase() + "s" }).joinToString(" ")}: " + top.joinToString(", ") { "${it.first} (${it.second})" } + ".",
                    top.map { it.first to it.second.toDouble() }, understood)
            }
            what.isBlank() -> Answer("I didn't catch which place", "Try including a place name or a category, like \"gym\", \"work\" or \"Supermarkets\".", understood = understood)
            Regex(" (when|what day) did i last| last time ").containsMatchIn(q) -> {
                val all = (if (placeHit != null && placeHit.value == what) visits.filter { it.placeId == placeHit.key } else visits.filter { cat != null && tree.isWithin(it.categoryId, cat.id) }).filter { it.startMs < now }
                val last = all.maxByOrNull { it.startMs } ?: return Answer("Never, as far as I know", "No visits to $what recorded.", understood = what)
                val ago = java.time.temporal.ChronoUnit.DAYS.between(date(last.startMs), today)
                Answer(date(last.startMs).format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM yyyy")),
                    "${if (ago == 0L) "Today" else "$ago days ago"}, for ${fmtDur(last.endMs - last.startMs)} at ${name(last.placeId!!)}.", understood = what)
            }
            Regex(" first (time|visit)").containsMatchIn(q) -> {
                val all = if (placeHit != null && placeHit.value == what) visits.filter { it.placeId == placeHit.key } else visits.filter { cat != null && tree.isWithin(it.categoryId, cat.id) }
                val first = all.minByOrNull { it.startMs } ?: return Answer("Never, as far as I know", "No visits to $what recorded.", understood = what)
                Answer(date(first.startMs).format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM yyyy")), "Your first recorded visit to ${name(first.placeId!!)}.", understood = what)
            }
            Regex(" how (much time|long)| hours ").containsMatchIn(q) -> {
                // Time counts wherever it falls in the period, even if the visit began before it.
                val aPlace = placeHit != null && placeHit.value == what
                fun List<TimeEntry>.asked() = filter { if (aPlace) it.placeId == placeHit!!.key else it.placeId != null && cat != null && tree.isWithin(it.categoryId, cat.id) }
                // At a place, all the time there counts. In a group, time worked from home is Work's and not Home's.
                val mine = if (aPlace) visits.asked() else counted.asked()
                fun within(v: TimeEntry, a: Long, b: Long): Long {
                    if (weekday == null) return clip(v, a, b)
                    var sum = 0L; var d = date(maxOf(v.startMs, a)); val last = date(minOf(v.endMs, b) - 1)
                    while (!d.isAfter(last)) { if (d.dayOfWeek == weekday) sum += clip(v, maxOf(a, start(d)), minOf(b, start(d.plusDays(1)))); d = d.plusDays(1) }
                    return sum
                }
                val inside = mine.filter { within(it, pStart, pEnd) > 0 }
                val ms = inside.sumOf { within(it, pStart, pEnd) }
                val home = if (!aPlace && cat != null && tree.isWithin(HomeWork.ID, cat.id)) fromHome.sumOf { within(it, pStart, pEnd) } else 0
                val times = visits.asked().count { within(it, pStart, pEnd) > 0 }
                val weeks = ((minOf(pEnd, now) - pStart) / (7 * 86_400_000.0)).coerceAtLeast(1.0)
                Answer(fmtDur(ms), "At $what ${pName ?: "in total"}: about ${fmtDur((ms / weeks).toLong())} a week, over $times ${if (times == 1) "visit" else "visits"}." + if (home >= 60_000) " ${fmtDur(home)} of it was from home." else "",
                    seriesFor(inside, pStart, pEnd) { v, a, b -> within(v, maxOf(a, pStart), minOf(b, pEnd)) / 3_600_000.0 }, understood)
            }
            else -> { // how often / how many times (the default)
                val weeks = ((minOf(pEnd, now) - pStart) / (7 * 86_400_000.0)).coerceAtLeast(1.0)
                val common = target.groupingBy { zdt(it.startMs).dayOfWeek }.eachCount().entries.sortedByDescending { it.value }.take(3)
                    .joinToString(", ") { it.key.name.take(3).lowercase().replaceFirstChar { c -> c.uppercase() } }
                val prevLen = pEnd - pStart
                val prevCount = if (pName != null) visits.count { it.startMs in (pStart - prevLen) until pStart && (if (placeHit != null && placeHit.value == what) it.placeId == placeHit.key else cat != null && tree.isWithin(it.categoryId, cat.id)) } else null
                Answer("${target.size} visits, ${fmtDur(target.sumOf { clip(it, pStart, pEnd) })}",
                    "About %.1f a week".format(target.size / weeks) + (if (common.isNotBlank()) ", usually $common." else ".") +
                        (prevCount?.let { " The period before: $it visits." } ?: ""),
                    seriesFor(target, pStart, pEnd) { v, a, b -> if (v.startMs in a until b) 1.0 else 0.0 }, understood)
            }
        }
    }

    private fun workedFromHome(from: Long, to: Long, period: String?, weekday: DayOfWeek?): Answer {
        val mine = fromHome.filter { clip(it, from, minOf(to, now)) > 0 && (weekday == null || zdt(it.startMs).dayOfWeek == weekday) }
        val on = mine.map { date(it.startMs) }.distinct().size
        val about = listOfNotNull("working from home", period, weekday?.let { "on " + it.name.lowercase().replaceFirstChar { c -> c.uppercase() } + "s" })
        return if (mine.isEmpty()) Answer("Not that I know of", "No days marked as worked from home${period?.let { " $it" }.orEmpty()}.", understood = about.joinToString(", "))
        else Answer(fmtDur(mine.sumOf { clip(it, from, minOf(to, now)) }), "Worked from home on $on ${if (on == 1) "day" else "days"}${period?.let { " $it" }.orEmpty()}.",
            seriesFor(mine, from, to) { v, a, b -> clip(v, maxOf(a, from), minOf(b, to, now)) / 3_600_000.0 }, about.joinToString(", "))
    }

    private fun seriesFor(list: List<TimeEntry>, s: Long, e: Long, value: (TimeEntry, Long, Long) -> Double): List<Pair<String, Double>> {
        val end = minOf(e, now)
        val days = (end - s) / 86_400_000L
        val byMonth = days > 70
        val buckets = mutableListOf<Pair<String, Pair<Long, Long>>>()
        var d = date(s)
        while (start(d) < end && buckets.size < 24) {
            val next = if (byMonth) d.withDayOfMonth(1).plusMonths(1) else d.plusWeeks(1)
            buckets += (if (byMonth) d.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() } else "${d.dayOfMonth}/${d.monthValue}") to (start(d) to start(next))
            d = next
        }
        return buckets.map { (label, r) -> label to list.sumOf { value(it, r.first, r.second) } }
    }

    private fun parsePeriod(q: String, today: LocalDate): Triple<Long, Long, String?> {
        val months = listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")
        val year = Regex(" (19|20)\\d\\d ").find(q)?.value?.trim()?.toInt()
        fun r(a: LocalDate, b: LocalDate, n: String) = Triple(start(a), start(b), n)
        months.forEachIndexed { i, m ->
            if (q.contains(" $m ") || q.contains(" ${m.take(3)} ")) {
                if (m == "may" && !Regex(" in may | may (19|20)\\d\\d ").containsMatchIn(q)) return@forEachIndexed
                var y = year ?: today.year
                if (year == null && YearMonth.of(y, i + 1).atDay(1).isAfter(today)) y -= 1
                val a = LocalDate.of(y, i + 1, 1)
                return r(a, a.plusMonths(1), "in ${m.replaceFirstChar { it.uppercase() }} $y")
            }
        }
        if (year != null) return r(LocalDate.of(year, 1, 1), LocalDate.of(year + 1, 1, 1), "in $year")
        val mon = today.with(DayOfWeek.MONDAY)
        return when {
            q.contains(" today ") -> r(today, today.plusDays(1), "today")
            q.contains(" yesterday ") -> r(today.minusDays(1), today, "yesterday")
            q.contains(" this week ") -> r(mon, mon.plusWeeks(1), "this week")
            q.contains(" last week ") -> r(mon.minusWeeks(1), mon, "last week")
            q.contains(" this month ") -> r(today.withDayOfMonth(1), today.withDayOfMonth(1).plusMonths(1), "this month")
            q.contains(" last month ") -> r(today.withDayOfMonth(1).minusMonths(1), today.withDayOfMonth(1), "last month")
            q.contains(" this year ") -> r(today.withDayOfYear(1), today.withDayOfYear(1).plusYears(1), "this year")
            q.contains(" last year ") -> r(today.withDayOfYear(1).minusYears(1), today.withDayOfYear(1), "last year")
            Regex(" (past|last) (\\d+) days ").find(q) != null -> {
                val n = Regex(" (past|last) (\\d+) days ").find(q)!!.groupValues[2].toLong()
                r(today.minusDays(n - 1), today.plusDays(1), "in the last $n days")
            }
            else -> Triple(visits.firstOrNull()?.startMs ?: 0L, now + 1, null)
        }
    }

    companion object {
        const val HOME = 1L
        const val WORK = 2L
        /** Longer than this with nothing recorded means the recorder was off. */
        private const val SILENCE_MS = 24 * 3_600_000L
        fun fmtDur(ms: Long): String {
            val m = abs(ms) / 60_000; val h = m / 60
            return when { h >= 100 -> "%,dh".format(h); h > 0 -> "${h}h %02dm".format(m % 60); else -> "${m}m" }
        }
    }
}
