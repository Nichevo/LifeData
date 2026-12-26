package app.lifedata.core

import java.time.format.DateTimeFormatter

/** The tags on one thing, saved as their ids with a comma either side of each: ",3,12,". Null is none. */
object TagIds {
    fun decode(text: String?): List<Long> = text?.split(',')?.mapNotNull { it.toLongOrNull() }.orEmpty()
    fun encode(ids: List<Long>): String? = ids.distinct().takeIf { it.isNotEmpty() }?.joinToString(",", ",", ",")
    fun join(a: String?, b: String?): String? = encode(decode(a) + decode(b))
    /** With [from] swapped for [into], or taken off when that's null. */
    fun swap(text: String?, from: Long, into: Long?): String? = encode(decode(text).mapNotNull { if (it == from) into else it })
}

/** What a tag stands for. The names are saved, so don't rename them. */
enum class TagKind(val one: String, val many: String) { PERSON("Person", "People"), PROJECT("Project", "Projects"), HOLIDAY("Holiday", "Holidays"), OTHER("Something else", "Other") }

/** Time that a tag can count: a visit, or a trip with no [placeId]. [id] tells apart the pieces of one visit or trip. */
data class TagStay(val id: Long, val span: Span, val placeId: Long?, val tags: List<Long>)

/** A whole day or a trip away, whose tags count for everything recorded in it. */
data class TagStretch(val span: Span, val tags: List<Long>)

/** What one tag adds up to in one stretch of time. */
data class TagTotal(val ms: Long, val visits: Int, val trips: Int, /** By place, longest first. Null is travelling. */ val places: List<Pair<Long?, Long>>)

/**
 * Time by tag. A visit on a day with the same tag still counts once. [stays] must not overlap, as
 * TimeSpent makes them.
 */
class TagTime(private val stays: List<TagStay>, private val stretches: List<TagStretch>) {
    /** A piece of a visit or trip that counts for a tag. */
    data class Piece(val id: Long, val span: Span, val placeId: Long?)

    private val known = HashMap<Long, List<Piece>>()

    fun pieces(tag: Long): List<Piece> = known.getOrPut(tag) {
        val whole = stretches.filter { tag in it.tags }.map { it.span }
        val joined = Covered(whole)
        stays.flatMap { s ->
            if (tag in s.tags) listOf(Piece(s.id, s.span, s.placeId))
            // What of it falls in a tagged day: all but the parts that don't.
            else if (whole.none { it.overlaps(s.span) }) emptyList()
            else Spans.subtract(s.span, joined.free(s.span), minMs = 1).map { Piece(s.id, it, s.placeId) }
        }.sortedBy { it.span.startMs }
    }

    fun total(tag: Long, fromMs: Long = Long.MIN_VALUE, toMs: Long = Long.MAX_VALUE): TagTotal {
        val cut = pieces(tag).mapNotNull { p -> Span(maxOf(p.span.startMs, fromMs), minOf(p.span.endMs, toMs)).takeIf { it.ms > 0 }?.let { p.copy(span = it) } }
        return TagTotal(
            cut.sumOf { it.span.ms }, cut.filter { it.placeId != null }.distinctBy { it.id }.size, cut.filter { it.placeId == null }.distinctBy { it.id }.size,
            cut.groupBy { it.placeId }.map { (p, l) -> p to l.sumOf { it.span.ms } }.sortedByDescending { it.second },
        )
    }

    /** One line for each piece, for a spreadsheet. [place] names a place, or gives null for one that's private. */
    fun csv(tag: String, id: Long, days: LocalDays, place: (Long) -> String?): String = buildString {
        fun cell(s: String) = if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
        append("tag,date,from,to,hours,place\n")
        val clock = DateTimeFormatter.ofPattern("HH:mm")
        for (p in pieces(id)) {
            val at = days.at(p.span.startMs)
            append(listOf(cell(tag), at.toLocalDate().toString(), clock.format(at), clock.format(days.at(p.span.endMs)), "%.2f".format(p.span.ms / 3_600_000.0),
                cell(if (p.placeId == null) "Travelling" else place(p.placeId) ?: "Private place")).joinToString(",")).append('\n')
        }
    }
}
