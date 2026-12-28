package app.lifedata.data

import app.lifedata.core.CategoryNode
import app.lifedata.core.CategoryTree
import app.lifedata.core.DayFeed
import app.lifedata.core.LocalDays
import app.lifedata.core.Period
import app.lifedata.core.Rollups
import app.lifedata.core.TagIds
import app.lifedata.core.TravelMode
import java.time.LocalDate

/** Tags on trips away that touch this time. */
private suspend fun Repository.awayTags(from: Long, to: Long): List<Long> = db.awayEdits().allNow().filter { !it.hidden && it.startMs < to && it.endMs > from }.flatMap { TagIds.decode(it.tags) }

/** The finished days before [today] with anything recorded, newest first: the ones [dayFeed] has a file for. */
suspend fun Repository.recordedDays(days: LocalDays, today: LocalDate): List<LocalDate> {
    val spans = db.visits().allNow().map { it.startMs to it.endMs } + db.trips().allNow().map { it.startMs to it.endMs }
    return spans.filter { (start, end) -> end > start }
        .flatMapTo(HashSet()) { (start, end) -> val last = days.date(end - 1); generateSequence(days.date(start)) { it.plusDays(1) }.takeWhile { it <= last } }
        .filter { it < today }.sortedDescending()
}

/** The file about [date] for your own apps, or null if nothing was recorded. Private places aren't named, and their time is counted as "Private". */
suspend fun Repository.dayFeed(date: LocalDate, days: LocalDays, parts: Set<DayFeed.Part>): String? {
    val from = days.startOf(date); val to = days.startOf(date.plusDays(1))
    val visits = db.visits().betweenNow(from, to); val trips = db.trips().betweenNow(from, to)
    if (visits.isEmpty() && trips.isEmpty()) return null
    val places = db.places().allNow(); val byId = places.associateBy { it.id }
    val tree = CategoryTree(db.categories().allNow().map { CategoryNode(it.id, it.name, it.parentId, it.colorArgb) })
    // Hours worked from home count as Work, except at a private home, whose time is all Private.
    val time = ShownTime(TimeSpent.entries(visits, trips, places), Rollups(tree, days), tree, emptyList(), db.worked(), db.sleeps().allNow().map { it.toCore() })
    val (hidden, open) = time.entries.partition { it.placeId?.let { p -> byId[p]?.isPrivate } == true }
    val minutes = time.rollups.totals(open, date, Period.DAY).filter { it.ms > 0 }.associate { it.category.name to it.ms } +
        hidden.sumOf { minOf(it.endMs, to) - maxOf(it.startMs, from) }.let { if (it > 0) mapOf(DayFeed.PRIVATE to it) else emptyMap() }
    val tags = db.tags().allNow().associate { it.id to it.name }
    fun names(ids: List<Long>) = ids.mapNotNull { tags[it] }
    val whole = db.dayTags().allNow().filter { it.day == date.toEpochDay() }.flatMap { TagIds.decode(it.tags) } + awayTags(from, to)
    return DayFeed.file(
        date, days, minutes,
        visits.map { v ->
            val p = byId[v.placeId]?.takeUnless { it.isPrivate }
            DayFeed.Visit(v.span, p?.name, tree.path(v.categoryOverrideId ?: p?.categoryId ?: CategoryTree.OTHER_ID).joinToString(" > ") { it.name }.ifEmpty { null }, names(TagIds.decode(v.tags)))
        },
        trips.map { t -> DayFeed.Trip(t.span, TravelMode.entries.firstOrNull { it.name == t.mode } ?: TravelMode.UNKNOWN, t.distanceM, names(TagIds.decode(t.tags))) },
        parts, names(whole.distinct()),
    )
}
