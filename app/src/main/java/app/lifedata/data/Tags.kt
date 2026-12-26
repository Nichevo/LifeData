package app.lifedata.data

import app.lifedata.core.ChangeWhat
import app.lifedata.core.Covered
import app.lifedata.core.LocalDays
import app.lifedata.core.Span
import app.lifedata.core.TagIds
import app.lifedata.core.TagKind
import app.lifedata.core.TagStay
import app.lifedata.core.TagStretch
import app.lifedata.core.TagTime
import app.lifedata.core.TripAway
import java.time.LocalDate

val TagEntity.tagKind: TagKind get() = TagKind.entries.firstOrNull { it.name == kind } ?: TagKind.OTHER

/** What new tags are coloured, one after another. */
private val COLORS = listOf(0xFFC2417F, 0xFF3B6FD8, 0xFFE07A2E, 0xFF7B5CD6, 0xFF1F9A8A, 0xFF2E9E5B, 0xFF8A6D3B, 0xFFB3261E)

/** The tag called [name], made if there isn't one yet. Returns its id. */
suspend fun Repository.addTag(name: String, kind: TagKind): Long = edit {
    val all = db.tags().allNow()
    all.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }?.id
        ?: db.tags().insert(TagEntity(name = name.trim(), kind = kind.name, colorArgb = COLORS.firstOrNull { c -> all.none { it.colorArgb == c } } ?: COLORS[all.size % COLORS.size]))
}

/** Puts a tag on a visit or takes it off. A tagged visit is kept as it is, like one with a note. */
suspend fun Repository.tagVisit(visit: VisitEntity, tag: Long, on: Boolean) = edit {
    saved(visit)?.let { db.visits().update(it.copy(tags = it.tags.with(tag, on))) }
}

suspend fun Repository.tagTrip(trip: TripEntity, tag: Long, on: Boolean) = edit {
    saved(trip)?.let { db.trips().update(it.copy(tags = it.tags.with(tag, on), source = if (it.source == "auto") "manual" else it.source)) }
}

suspend fun Repository.tagDay(date: LocalDate, tag: Long, on: Boolean) = edit {
    val day = date.toEpochDay()
    val had = db.dayTags().allNow().filter { it.day == day }
    had.forEach { db.dayTags().delete(it.id) }
    TagIds.encode(had.flatMap { TagIds.decode(it.tags) }).with(tag, on)?.let { db.dayTags().insert(DayTagsEntity(day = day, tags = it)) }
}

suspend fun Repository.tagAway(trip: TripAway, tag: Long, on: Boolean) = edit {
    val saved = trip.edit?.let { db.awayEdits().byIdNow(it.id) }
    if (saved != null) db.awayEdits().update(saved.copy(tags = saved.tags.with(tag, on)))
    else if (on) db.awayEdits().insert(AwayEditEntity(startMs = trip.span.startMs, endMs = trip.span.endMs, tags = TagIds.encode(listOf(tag))))
}

private fun String?.with(tag: Long, on: Boolean): String? = TagIds.encode(TagIds.decode(this) - tag + if (on) listOf(tag) else emptyList())

/** Changes what a tag is called and what it stands for. */
suspend fun Repository.renameTag(id: Long, name: String, kind: TagKind) = noted(ChangeWhat.TAG_NAME) { noting ->
    noting.about = id
    db.tags().byIdNow(id)?.let { if (name.isNotBlank()) db.tags().update(it.copy(name = name.trim(), kind = kind.name)) }
}

/** Everything tagged [from] becomes tagged [into], and [from] goes. */
suspend fun Repository.mergeTags(from: Long, into: Long) = noted(ChangeWhat.MERGED_TAGS) { noting ->
    if (from == into || db.tags().byIdNow(into) == null) return@noted
    noting.about = into
    swapTag(from, into)
}

/** Takes a tag off everything. The visits and trips themselves stay. */
suspend fun Repository.deleteTag(id: Long) = noted(ChangeWhat.DELETED_TAG) { noting -> noting.about = id; swapTag(id, null) }

private suspend fun Repository.swapTag(from: Long, into: Long?) {
    fun has(tags: String?) = from in TagIds.decode(tags)
    db.visits().allNow().filter { has(it.tags) }.forEach { v ->
        val tags = TagIds.swap(v.tags, from, into)
        // It's been left alone by detection because of its tag, so go on leaving it alone.
        db.visits().update(v.copy(tags = tags, locked = v.locked || tags == null))
    }
    db.trips().allNow().filter { has(it.tags) }.forEach { db.trips().update(it.copy(tags = TagIds.swap(it.tags, from, into))) }
    db.awayEdits().allNow().filter { has(it.tags) }.forEach { db.awayEdits().update(it.copy(tags = TagIds.swap(it.tags, from, into))) }
    db.dayTags().allNow().filter { has(it.tags) }.forEach { d ->
        db.dayTags().delete(d.id)
        TagIds.swap(d.tags, from, into)?.let { db.dayTags().insert(DayTagsEntity(day = d.day, tags = it)) }
    }
    db.tags().delete(from)
}

/** Everything that tags count. No moment counts twice for one tag, as in [TimeSpent]. */
fun tagTime(visits: List<VisitEntity>, trips: List<TripEntity>, dayTags: List<DayTagsEntity>, away: List<TripAway>, days: LocalDays): TagTime {
    val counted = Covered(visits.map { it.span })
    return TagTime(
        visits.map { TagStay(it.id, it.span, it.placeId, TagIds.decode(it.tags)) } +
            trips.flatMap { t -> counted.free(t.span).also { counted.add(t.span) }.map { TagStay(t.id, it, null, TagIds.decode(t.tags)) } },
        dayTags.map { d -> LocalDate.ofEpochDay(d.day).let { TagStretch(Span(days.startOf(it), days.startOf(it.plusDays(1))), TagIds.decode(d.tags)) } } +
            away.filter { it.edit?.tags?.isNotEmpty() == true }.map { TagStretch(it.span, it.edit!!.tags) },
    )
}

/** Tags to offer for a visit to [placeId]: ones used there before, the most used first, then others you've used lately. */
fun suggestTags(tags: List<TagEntity>, visits: List<VisitEntity>, placeId: Long?, except: List<Long>): Pair<List<TagEntity>, List<TagEntity>> {
    val byId = tags.associateBy { it.id }
    val here = visits.filter { it.placeId == placeId }.flatMap { TagIds.decode(it.tags) }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
    val lately = visits.filter { it.tags != null }.sortedByDescending { it.startMs }.flatMap { TagIds.decode(it.tags) }.distinct()
    val first = here.filter { it !in except }.mapNotNull { byId[it] }
    val rest = (lately + tags.map { it.id }).distinct().filter { it !in except }.mapNotNull { byId[it] } - first.toSet()
    return first to rest
}
