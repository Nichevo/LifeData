package app.lifedata.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** An entry from your time tracker. [work] is false for breaks, and for activities you've said aren't work. */
data class Tracked(
    val id: String, val startMs: Long, val endMs: Long, val activity: String, val work: Boolean = true,
    val tags: List<String> = emptyList(), val note: String? = null, /** The activity's own colour there. */ val colorArgb: Long? = null,
)

/** What EARLY's API sends and expects. Its times are UTC, without saying so. */
object Early {
    const val URL = "https://api.early.app/api/v4"
    /** An entry this long may be one that was left running. */
    const val LONG_MS = 5 * 3_600_000L
    private val at = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS")
    private val breaks = Regex("\\b(break|breaks|lunch)\\b", RegexOption.IGNORE_CASE)

    private val mark = Regex("<\\{\\{\\|[a-z]\\|\\d+\\|\\}\\}>")

    private fun color(hex: String?): Long? = hex?.removePrefix("#")?.takeIf { it.length == 6 }?.toLongOrNull(16)?.or(0xFF000000)
    fun isBreak(activity: String) = breaks.containsMatchIn(activity)
    fun time(ms: Long): String = LocalDateTime.ofEpochSecond(Math.floorDiv(ms, 1000L), Math.floorMod(ms, 1000L).toInt() * 1_000_000, ZoneOffset.UTC).format(at)
    /** Entries that ran at any time in [from] until [to]. */
    fun entriesPath(from: Long, to: Long) = "/time-entries/${time(from)}/${time(to)}"
    fun signIn(key: String, secret: String): String = JsonObject(mapOf("apiKey" to JsonPrimitive(key), "apiSecret" to JsonPrimitive(secret))).toString()
    fun token(body: String): String? = text(Json.parseToJsonElement(body).jsonObject["token"])

    /** The finished entries in [body], leaving out any that can't be read. Activities in [notWork] and breaks don't count. */
    fun entries(body: String, notWork: (String) -> Boolean = ::isBreak): List<Tracked> =
        Json.parseToJsonElement(body).jsonObject.getValue("timeEntries").jsonArray.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = text(o["id"]) ?: return@mapNotNull null
            val span = o["duration"] as? JsonObject
            val from = ms(text(span?.get("startedAt"))) ?: return@mapNotNull null
            val to = ms(text(span?.get("stoppedAt"))) ?: return@mapNotNull null
            val about = o["activity"] as? JsonObject; val note = o["note"] as? JsonObject
            val activity = text(about?.get("name"))?.trim()?.ifEmpty { null } ?: "Unnamed"
            val tags = (note?.get("tags") as? JsonArray).orEmpty().mapNotNull { t -> text((t as? JsonObject)?.get("label"))?.trim()?.ifEmpty { null } }
            // The text has a mark where each tag or person goes: <{{|t|12|}}>.
            val words = text(note?.get("text"))?.replace(mark, " ")?.replace(Regex("[ \\t]+"), " ")?.trim()?.ifEmpty { null }
            if (to > from) Tracked(id, from, to, activity, !notWork(activity), tags, words, color(text(about?.get("color")))) else null
        }.distinctBy { it.id }.sortedBy { it.startMs }

    private fun text(e: JsonElement?) = (e as? JsonPrimitive)?.contentOrNull
    private fun ms(s: String?): Long? = s?.let { t ->
        runCatching { OffsetDateTime.parse(t.replace(Regex("([+-]\\d{2})(\\d{2})$"), "$1:$2")).toInstant().toEpochMilli() }
            .recoverCatching { LocalDateTime.parse(t).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
    }
}

/**
 * When you were working: the days you've given hours for, and what your time tracker has for the
 * rest. What you say about a day wins over the tracker, a "no" too.
 */
class Worked(val said: List<HomeWorkDay>, val answered: Set<LocalDate> = said.map { it.date }.toSet(), val tracked: List<Tracked> = emptyList()) {
    val isEmpty: Boolean get() = said.isEmpty() && tracked.none { it.work }

    fun spans(days: LocalDays, asleep: List<Asleep> = emptyList()): List<Span> {
        val work = Spans.union(tracked.filter { it.work }.map { Span(it.startMs, it.endMs) })
        val own = Spans.union(answered.map { Span(days.startOf(it), days.startOf(it.plusDays(1))) })
        val rest = if (own.isEmpty()) work else work.flatMap { Spans.subtract(it, own, 0) }
        val sleeps = Spans.union(asleep.map { Span(it.startMs, it.endMs) })
        val awake = if (sleeps.isEmpty()) rest else rest.flatMap { Spans.subtract(it, sleeps, 0) }
        return Spans.union(HomeWork.spans(said, days, asleep) + awake)
    }

    /** Days there's nothing to ask about. */
    fun known(days: LocalDays): Set<LocalDate> = answered + tracked.filter { it.work }.flatMap { listOf(days.date(it.startMs), days.date(it.endMs - 1)) }

    companion object { val NONE = Worked(emptyList()) }
}
