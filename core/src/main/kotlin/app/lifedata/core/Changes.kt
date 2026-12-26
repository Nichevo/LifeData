package app.lifedata.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A saved row, by column: whole numbers are [Long]s, others [Double]s, and the rest text or null. */
typealias Fields = Map<String, Any?>

/** One row that a change touched. A row it added has no [before], and one it deleted no [after]. */
data class RowChange(
    val table: String, val id: Long, val before: Fields?,
    /** Only what differs from [before], where there is one. */ val after: Fields?,
) {
    /** The whole row as the change left it. */
    val now: Fields? get() = after?.let { before.orEmpty() + it }
    val added: Boolean get() = before == null
    val gone: Boolean get() = after == null
    fun changed(field: String): Boolean = before != null && after != null && field in after
}

/** Something you changed about your records, exactly as it was and as it became, so it can be undone. */
class ChangeSet(
    val rows: List<RowChange>,
    /** The highest id in each table once it was done, so that what was recorded since can be told apart. */ val tops: Map<String, Long> = emptyMap(),
    /** The id of the visit, trip, place, group or tag it was about. */ val about: Long? = null,
) {
    fun of(table: String): List<RowChange> = rows.filter { it.table == table }

    /** The time it moved about: every visit, trip and deleted stretch it added, changed or took away. */
    val spans: List<Span> by lazy {
        rows.filter { it.table in TIMED && (it.added || it.gone || it.changed("startMs") || it.changed("endMs")) }
            .flatMap { listOfNotNull(it.before?.span(), it.now?.span()) }.filter { it.ms > 0 }
    }
    private val keys by lazy { rows.mapTo(HashSet()) { it.table to it.id } }

    /** Whether it touched something that [later] changed again, so [later] has to be undone first. */
    fun isUnder(later: ChangeSet): Boolean = later.keys.any { it in keys } || later.spans.any { l -> spans.any { it.overlaps(l) } }

    fun encode(): String = buildJsonObject {
        about?.let { put("about", it) }
        put("tops", buildJsonObject { tops.forEach { (t, id) -> put(t, id) } })
        putJsonArray("rows") {
            rows.forEach { r ->
                addJsonObject { put("table", r.table); put("id", r.id); r.before?.let { put("before", json(it)) }; r.after?.let { put("after", json(it)) } }
            }
        }
    }.toString()

    companion object {
        private val TIMED = setOf("visits", "trips", "removed")

        fun decode(text: String): ChangeSet {
            val o = Json.parseToJsonElement(text).jsonObject
            return ChangeSet(
                o.getValue("rows").jsonArray.map { e ->
                    val r = e.jsonObject
                    RowChange(r.getValue("table").jsonPrimitive.content, r.getValue("id").jsonPrimitive.content.toLong(), r["before"]?.let(::fields), r["after"]?.let(::fields))
                },
                o["tops"]?.jsonObject.orEmpty().mapValues { it.value.jsonPrimitive.content.toLong() }, o["about"]?.jsonPrimitive?.longOrNull,
            )
        }

        /**
         * What happened to one [table], from its rows that were there [before] and aren't now, and
         * the ones there [after] that weren't. Detection can take a row out and put the same one
         * back under a new id, which is no change.
         */
        fun rows(table: String, before: List<Fields>, after: List<Fields>): List<RowChange> {
            val was = before.associateBy { it.id }; val now = after.associateBy { it.id }
            val both = was.keys intersect now.keys
            val gone = (was - both).toMutableMap(); val added = (now - both).toMutableMap()
            val byContent = gone.entries.groupBy({ it.value - "id" }, { it.key }).mapValues { it.value.toMutableList() }
            added.entries.toList().forEach { (id, row) -> byContent[row - "id"]?.removeFirstOrNull()?.let { gone -= it; added -= id } }
            return both.map { id -> RowChange(table, id, was[id], now.getValue(id).filter { (k, v) -> was.getValue(id)[k] != v }) } +
                gone.map { (id, r) -> RowChange(table, id, r, null) } + added.map { (id, r) -> RowChange(table, id, null, r) }
        }

        private val Fields.id get() = this["id"] as Long
        private fun json(f: Fields) = buildJsonObject {
            f.forEach { (k, v) -> put(k, when (v) { null -> JsonNull; is Double -> JsonPrimitive(v); is Number -> JsonPrimitive(v.toLong()); else -> JsonPrimitive(v.toString()) }) }
        }
        private fun fields(e: JsonElement): Fields = (e as JsonObject).mapValues { (_, v) ->
            val p = v.jsonPrimitive
            when { p is JsonNull -> null; p.isString -> p.content; else -> p.content.toLongOrNull() ?: p.content.toDouble() }
        }
    }
}

fun Fields.span(): Span? = (this["startMs"] as? Long)?.let { s -> (this["endMs"] as? Long)?.let { e -> Span(s, e) } }

/** The kinds that Recently changed can be narrowed to. */
enum class ChangeKind { CORRECTED, MERGED, DELETED }

/** What you did. The names are saved, so don't rename them. */
enum class ChangeWhat(val kind: ChangeKind) {
    DELETED_VISIT(ChangeKind.DELETED), DELETED_DAY(ChangeKind.DELETED), DELETED_GROUP(ChangeKind.DELETED), DELETED_TAG(ChangeKind.DELETED),
    MERGED_PLACES(ChangeKind.MERGED), JOINED_TRIPS(ChangeKind.MERGED), MERGED_TAGS(ChangeKind.MERGED),
    ADDED_VISIT(ChangeKind.CORRECTED), MOVED_VISIT(ChangeKind.CORRECTED), VISIT_GROUP(ChangeKind.CORRECTED), VISIT_TIMES(ChangeKind.CORRECTED), SPLIT_VISIT(ChangeKind.CORRECTED),
    NOTE(ChangeKind.CORRECTED), TRIP_TYPE(ChangeKind.CORRECTED), RESET_TRIP(ChangeKind.CORRECTED), JOURNEY(ChangeKind.CORRECTED),
    PLACE_GROUP(ChangeKind.CORRECTED), PLACE_NAME(ChangeKind.CORRECTED), PLACE_PRIVATE(ChangeKind.CORRECTED), PLACE_BORDER(ChangeKind.CORRECTED), PLACE_ZONE(ChangeKind.CORRECTED),
    GROUP(ChangeKind.CORRECTED), ROUTE(ChangeKind.CORRECTED), AWAY(ChangeKind.CORRECTED), TAG_NAME(ChangeKind.CORRECTED), HOME_WORK(ChangeKind.CORRECTED),
}

/** Puts a change into words. Names come from the change itself where it holds them, and otherwise from what's saved now. */
class ChangeWords(
    private val set: ChangeSet, private val what: ChangeWhat,
    private val placeNow: (Long) -> String?, private val groupNow: (Long) -> String?,
    private val visitsAt: (Long) -> Int,
    /** "Tue 22 December" */ private val day: (Long) -> String, /** "6:21 to 6:40 am" */ private val times: (Span) -> String,
    private val clock: (Long) -> String, private val length: (Long) -> String, private val distance: (Double) -> String, private val mode: (String) -> String,
    private val tagNow: (Long) -> String? = { null },
) {
    private val worked = set.of("home_work")
    private val visits = set.of("visits"); private val trips = set.of("trips"); private val places = set.of("places")
    private fun RowChange.id(f: String, now: Boolean) = (if (now) this.now else before)?.get(f) as? Long
    private fun Fields.text(f: String) = this[f] as? String
    private fun place(id: Long?): String = id?.let { i -> places.firstOrNull { it.id == i }?.let { (it.before ?: it.now)?.text("name") } ?: placeNow(i) } ?: "A place"
    private fun group(id: Long?): String = id?.let { i -> set.of("categories").firstOrNull { it.id == i }?.let { (it.before ?: it.now)?.text("name") } ?: groupNow(i) } ?: "Other"
    private fun main(list: List<RowChange>) = list.firstOrNull { it.id == set.about } ?: list.firstOrNull { it.gone } ?: list.firstOrNull()
    private fun count(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"
    private fun at(f: Fields?) = f?.span()?.let { "${day(it.startMs)}, ${times(it)}" }.orEmpty()
    private fun visitPlace(r: RowChange?) = place((r?.before ?: r?.now)?.get("placeId") as? Long)

    private companion object {
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMMM", Locale.ENGLISH)
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
    }

    val title: String get() = when (what) {
        ChangeWhat.DELETED_VISIT -> "Deleted a visit"
        ChangeWhat.DELETED_DAY -> "Deleted a day"
        ChangeWhat.DELETED_GROUP -> "Deleted a group"
        ChangeWhat.DELETED_TAG -> "Deleted a tag"
        ChangeWhat.MERGED_PLACES -> "Merged two places"
        ChangeWhat.JOINED_TRIPS -> "Joined two trips"
        ChangeWhat.MERGED_TAGS -> "Merged two tags"
        ChangeWhat.ADDED_VISIT -> "Added a visit"
        ChangeWhat.MOVED_VISIT -> "Changed where you were"
        ChangeWhat.VISIT_GROUP -> "Filed a visit under " + group(main(visits)?.id("categoryOverrideId", true))
        ChangeWhat.VISIT_TIMES -> "Changed times"
        ChangeWhat.SPLIT_VISIT -> "Split a visit"
        ChangeWhat.NOTE -> main(visits).let { if (it?.now?.get("note") == null) "Removed a note" else if (it.before?.get("note") == null) "Added a note" else "Changed a note" }
        ChangeWhat.TRIP_TYPE -> (if (trips.size == 1) "Changed a trip to " else "Changed ${trips.size} trips to ") + mode(trips.firstOrNull()?.now?.text("mode").orEmpty())
        ChangeWhat.RESET_TRIP -> "Undid your changes to a trip"
        ChangeWhat.JOURNEY -> if (set.of("journey_marks").any { !it.gone && it.now?.get("together") == 1L }) "Made two trips one journey" else "Split a journey"
        ChangeWhat.PLACE_GROUP -> (if (places.size == 1) "Moved a place to " else "Moved ${places.size} places to ") + group(places.firstOrNull()?.id("categoryId", true))
        ChangeWhat.PLACE_NAME -> "Renamed a place"
        ChangeWhat.PLACE_PRIVATE -> if (main(places)?.now?.get("isPrivate") == 1L) "Made a place private" else "Made a place not private"
        ChangeWhat.PLACE_BORDER -> main(places).let { if (it?.now?.get("area") == null) "Removed a border" else if (it.before?.get("area") == null) "Drew a border" else "Changed a border" }
        ChangeWhat.PLACE_ZONE -> "Changed the zones in a place"
        ChangeWhat.GROUP -> main(set.of("categories")).let { if (it?.changed("name") == true) "Renamed a group" else if (it?.changed("parentId") == true) "Moved a group" else "Recoloured a group" }
        ChangeWhat.ROUTE -> if (set.of("route_rules").any { !it.gone }) "Set a route’s type" else "Stopped setting a route’s type"
        ChangeWhat.AWAY -> main(set.of("away_edits")).let { if (it?.now?.get("hidden") == 1L && it.before?.get("hidden") != 1L) "Took out a trip away" else "Changed a trip away" }
        ChangeWhat.TAG_NAME -> "Changed a tag"
        ChangeWhat.HOME_WORK -> worked.count { !it.gone && it.now?.get("worked") == 1L }.let { n -> if (n > 1) "Counted $n days as worked from home" else if (n == 1) "Counted a day as worked from home" else "Said you didn’t work from home" }
    }

    val detail: String get() = when (what) {
        ChangeWhat.DELETED_VISIT -> main(visits).let { "${visitPlace(it)}, ${at(it?.before)}" }
        ChangeWhat.DELETED_DAY -> {
            val from = set.of("removed").mapNotNull { it.now?.span() }.maxByOrNull { it.ms }?.startMs
            listOfNotNull(from?.let(day), listOfNotNull(visits.count { !it.added }.takeIf { it > 0 }?.let { count(it, "visit") }, trips.count { it.gone }.takeIf { it > 0 }?.let { count(it, "trip") }).joinToString(", ").ifBlank { null }).joinToString(". ")
        }
        ChangeWhat.DELETED_GROUP -> group(set.about) + places.size.let { if (it > 0) ". ${count(it, "place")} moved" else "" }
        ChangeWhat.DELETED_TAG, ChangeWhat.TAG_NAME -> named("tags")
        ChangeWhat.MERGED_TAGS -> set.of("tags").firstOrNull { it.gone }?.before?.text("name").orEmpty() + " into " + (set.about?.let(tagNow) ?: "another tag")
        ChangeWhat.MERGED_PLACES -> "${place(places.firstOrNull { it.gone }?.id)} into ${place(set.about)}, ${count(visits.size, "visit")} moved"
        ChangeWhat.JOINED_TRIPS -> {
            val kept = main(trips); val end = kept?.before?.span()?.endMs
            val next = trips.filter { it.gone }.mapNotNull { it.before?.span() }.maxByOrNull { it.endMs }
            at(kept?.now) + if (end != null && next != null && next.startMs > end) ", over a ${length(next.startMs - end)} stop" else ""
        }
        ChangeWhat.ADDED_VISIT -> visits.filter { it.added && it.after?.get("source") == "manual" }.maxByOrNull { it.after?.span()?.ms ?: 0 }.let { "${visitPlace(it)}, ${at(it?.now)}" }
        ChangeWhat.MOVED_VISIT -> main(visits).let { "${place(it?.id("placeId", true))}, was ${visitPlace(it)}. ${at(it?.now)}" }
        ChangeWhat.VISIT_GROUP -> main(visits).let { "${visitPlace(it)}, ${at(it?.now)}" }
        ChangeWhat.NOTE -> main(visits).let { "${visitPlace(it)}, ${at(it?.now)}" }
        ChangeWhat.VISIT_TIMES -> main(visits).let { v ->
            val was = v?.before?.span(); val now = v?.now?.span()
            if (was == null || now == null) visitPlace(v) else "${visitPlace(v)}, ${day(now.startMs)}. Now ${times(now)}, was ${times(was)}"
        }
        ChangeWhat.SPLIT_VISIT -> main(visits).let { v -> v?.now?.span()?.let { "${visitPlace(v)}, ${day(it.startMs)}, at ${clock(it.endMs)}" }.orEmpty() }
        ChangeWhat.TRIP_TYPE -> trips.firstOrNull()?.let { t ->
            val km = (t.before?.get("distanceM") as? Number)?.toDouble()
            "Was ${mode(t.before?.text("mode").orEmpty())}. " + if (trips.size == 1) at(t.now) + km?.let { ", " + distance(it) }.orEmpty() else "The first was on ${trips.mapNotNull { it.now?.span()?.startMs }.minOrNull()?.let(day)}"
        }.orEmpty()
        ChangeWhat.RESET_TRIP -> at(main(trips)?.before)
        ChangeWhat.JOURNEY -> set.of("journey_marks").lastOrNull()?.let { (it.now ?: it.before)?.span() }?.let { "${day(it.startMs)}, at ${clock(it.startMs)}" }.orEmpty()
        ChangeWhat.PLACE_GROUP -> if (places.size == 1) places[0].let { p -> "${place(p.id)} was under ${group(p.id("categoryId", false))}" + visitsAt(p.id).let { if (it > 0) ". ${count(it, "visit")} changed" else "" } }
            else places.take(3).joinToString(", ") { place(it.id) } + if (places.size > 3) " and ${places.size - 3} more" else ""
        ChangeWhat.PLACE_NAME -> main(places).let { "${it?.now?.text("name")}, was ${it?.before?.text("name")}" }
        ChangeWhat.PLACE_BORDER -> place(set.about) + places.count { it.gone }.let { if (it > 0) ". ${count(it, "place")} inside it folded in" else "" }
        ChangeWhat.PLACE_PRIVATE, ChangeWhat.PLACE_ZONE -> place(set.about)
        ChangeWhat.GROUP -> main(set.of("categories")).let { c ->
            when {
                c?.changed("name") == true -> named("categories")
                c?.changed("parentId") == true -> group(c.id) + ". " + (c.id("parentId", true)?.let { "Now in ${group(it)}" } ?: "Now on its own")
                else -> group(set.about)
            }
        }
        ChangeWhat.ROUTE -> set.of("route_rules").let { l -> l.firstOrNull { !it.gone } ?: l.firstOrNull() }.let { r ->
            val f = r?.now ?: r?.before
            "${place(f?.get("placeA") as? Long)} and ${place(f?.get("placeB") as? Long)}. " + if (r?.gone == false) "Always ${mode(f?.text("mode").orEmpty())}" else "Judged each time"
        }
        ChangeWhat.HOME_WORK -> worked.mapNotNull { r -> ((r.now ?: r.before)?.get("day") as? Long)?.let { it to (r.now ?: r.before)!! } }.sortedBy { it.first }.let { l ->
            fun date(day: Long) = LocalDate.ofEpochDay(day).format(DATE)
            fun min(f: Fields, k: String) = HomeWork.time((f[k] as? Long ?: 0).toInt()).format(TIME).lowercase()
            if (l.size == 1) l[0].let { (d, f) -> date(d) + if (f["worked"] == 1L) ", ${min(f, "startMin")} to ${min(f, "endMin")}" else "" }
            else if (l.isEmpty()) "" else "${date(l.first().first)} to ${date(l.last().first)}"
        }
        ChangeWhat.AWAY -> main(set.of("away_edits")).let { a -> (a?.now ?: a?.before)?.let { f -> listOfNotNull(f.text("name"), f.span()?.let { "${day(it.startMs)} to ${day(it.endMs)}" }).joinToString(", ") } }.orEmpty()
    }

    private fun named(table: String) = main(set.of(table)).let { r ->
        val was = r?.before?.text("name"); val now = r?.now?.text("name")
        if (was != null && now != null && was != now) "$now, was $was" else now ?: was.orEmpty()
    }

    /** What undoing it brings back, in whole sentences. */
    val undoing: String get() {
        val said = mutableListOf<String>()
        val back = visits.filter { it.gone }.sortedByDescending { it.before?.span()?.ms ?: 0 }
        if (what == ChangeWhat.DELETED_DAY) said += "Everything from that day comes back: ${count(visits.count { !it.added }, "visit")}, ${count(trips.count { it.gone }, "trip")} and the GPS points."
        else {
            places.filter { it.gone }.let { gone ->
                if (gone.size == 1) said += "${place(gone[0].id)} becomes a place of its own again" + visits.count { it.changed("placeId") }.let { if (it > 0) ", with its ${count(it, "visit")}" else "" } + "."
                else if (gone.size > 1) said += "${gone.size} places become places of their own again, with their visits."
            }
            if (back.size in 1..2) back.forEach { said += "${visitPlace(it)} comes back, ${it.before?.span()?.let(times)}." }
            else if (back.size > 2) said += "${back.size} visits come back."
            visits.filter { it.changed("startMs") || it.changed("endMs") }.let { moved ->
                moved.take(2).forEach { said += "${visitPlace(it)} goes back to ${it.before?.span()?.let(times)}." }
                if (moved.size > 2) said += "${count(moved.size - 2, "other visit")} ${if (moved.size == 3) "goes" else "go"} back to the times they had."
            }
            visits.filter { it.changed("placeId") }.takeIf { places.none { p -> p.gone } && it.isNotEmpty() }?.let { said += "The visit goes back to ${visitPlace(it[0])}." }
            visits.filter { it.added && it.after?.get("source") == "manual" }.takeIf { it.isNotEmpty() && what == ChangeWhat.ADDED_VISIT }?.let { said += "The visit you added goes." }
            trips.count { it.gone }.let { n -> if (what == ChangeWhat.JOINED_TRIPS) said += "It becomes two trips again." else if (n > 0) said += if (n == 1) "A trip there comes back." else "$n trips there come back." }
            if (what == ChangeWhat.TRIP_TYPE) said += if (trips.size == 1) "The trip goes back to ${mode(trips[0].before?.text("mode").orEmpty())}." else "The ${trips.size} trips go back to ${mode(trips[0].before?.text("mode").orEmpty())}."
            if (what == ChangeWhat.PLACE_GROUP) said += if (places.size == 1) "${place(places[0].id)} goes back to ${group(places[0].id("categoryId", false))}." else "The ${places.size} places go back to where they were."
            if (what == ChangeWhat.DELETED_GROUP) said += "${group(set.about)} comes back" + places.size.let { if (it > 0) ", with its ${count(it, "place")}" else "" } + "."
            if (what == ChangeWhat.DELETED_TAG) said += "The tag comes back on everything that had it."
            if (what == ChangeWhat.MERGED_TAGS) said += "They become two tags again, each on what it was on."
        }
        return said.joinToString(" ").ifBlank { "It goes back to how it was before." }
    }
}
