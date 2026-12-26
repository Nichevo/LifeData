package app.lifedata.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.LocalDate
import kotlin.math.roundToLong

/** One day as a small JSON file for your own apps to read. */
object DayFeed {
    enum class Part { MINUTES, VISITS, TRIPS, TAGS }

    /** The whole file for [date], as text. */
    fun file(date: LocalDate, days: LocalDays, minutes: Map<String, Long>, visits: List<Visit>, trips: List<Trip>, parts: Set<Part>, tags: List<String> = emptyList()): String =
        text(build(date, days, minutes, visits, trips, parts, tags))

    /** A visit, with its group's full path. One at a private place has neither name nor group. */
    data class Visit(val span: Span, val place: String?, val group: String?, val tags: List<String> = emptyList())
    data class Trip(val span: Span, val mode: TravelMode, val distanceM: Double, val tags: List<String> = emptyList())

    /** What time at a private place is counted under. */
    const val PRIVATE = "Private"

    /**
     * [minutes] is time by top-level group, in milliseconds. Visits and trips that run past midnight
     * are cut there, so every file is about its own day, and clock times are the ones where you were.
     */
    internal fun build(date: LocalDate, days: LocalDays, minutes: Map<String, Long>, visits: List<Visit>, trips: List<Trip>, parts: Set<Part>, tags: List<String> = emptyList()): JsonObject {
        val day = Span(days.startOf(date), days.startOf(date.plusDays(1)))
        fun clock(ms: Long) = if (ms >= day.endMs) "24:00" else days.at(maxOf(ms, day.startMs)).let { "%02d:%02d".format(it.hour, it.minute) }
        fun JsonObjectBuilder.times(s: Span) { put("from", clock(s.startMs)); put("to", clock(s.endMs)) }
        fun JsonObjectBuilder.tagged(tags: List<String>) { if (Part.TAGS in parts && tags.isNotEmpty()) putJsonArray("tags") { tags.forEach { add(JsonPrimitive(it)) } } }
        return buildJsonObject {
            put("date", date.toString())
            // The ones on the whole day, or on the trip away it was part of.
            tagged(tags)
            if (Part.MINUTES in parts) putJsonObject("minutes") {
                minutes.entries.sortedByDescending { it.value }.forEach { (group, ms) -> (ms / 60_000.0).roundToLong().takeIf { it > 0 }?.let { put(group, it) } }
            }
            if (Part.VISITS in parts) putJsonArray("visits") {
                visits.filter { it.place != null && it.span.overlaps(day) }.sortedBy { it.span.startMs }.forEach { v ->
                    addJsonObject { put("place", v.place); v.group?.let { put("group", it) }; times(v.span); tagged(v.tags) }
                }
            }
            if (Part.TRIPS in parts) putJsonArray("trips") {
                trips.filter { it.span.overlaps(day) }.sortedBy { it.span.startMs }.forEach { t ->
                    addJsonObject { put("mode", t.mode.name.lowercase()); times(t.span); put("km", JsonPrimitive((t.distanceM / 100).roundToLong() / 10.0)); tagged(t.tags) }
                }
            }
        }
    }

    /** Laid out for reading: each visit and trip on a line of its own. */
    internal fun text(o: JsonObject): String = o.entries.joinToString(",\n", "{\n", "\n}\n") { (k, v) ->
        "  \"$k\": " + if (v is kotlinx.serialization.json.JsonArray && v.isNotEmpty()) v.joinToString(",\n", "[\n", "\n  ]") { "    $it" } else v.toString()
    }
}
