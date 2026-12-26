package app.lifedata.core

import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** What the trips away need to know about a place. */
data class AwayPlace(val id: Long, val name: String, val town: String?, val country: String?, val lat: Double, val lon: Double, val isHome: Boolean) {
    /** What you'd say when asked where you were: the town, or the place itself when that isn't known. */
    val label: String get() = town?.takeIf { it.isNotBlank() } ?: name
}

/** Your changes to one trip away, matched to it by the time it covers. */
data class AwayEdit(val id: Long, val span: Span, val name: String? = null, val hidden: Boolean = false, /** You chose the dates yourself. */ val dates: Boolean = false, val tags: List<Long> = emptyList())

/** Nights in a row in one town. */
data class Slept(val label: String, val from: LocalDate, val nights: Int, val placeId: Long, val lat: Double, val lon: Double) {
    val to: LocalDate get() = from.plusDays(nights.toLong())
}

data class TripAway(
    val span: Span, val start: LocalDate, val end: LocalDate, val name: String, val slept: List<Slept>,
    val placeIds: Set<Long>, val towns: Set<String>, /** Other than the one you live in. */ val countries: Set<String>,
    val furthestM: Double, val ongoing: Boolean, val edit: AwayEdit?,
) {
    val nights: Int get() = ChronoUnit.DAYS.between(start, end).toInt().coerceAtLeast(1)
    /** How many of its nights fell in [year]. */
    fun nightsIn(year: Int): Int = (0 until nights).count { start.plusDays(it.toLong()).year == year }
}

/**
 * Finds the times you slept away from home, from visits alone, so it works for imported years too.
 * [minM] is how far from home a night has to be to count.
 */
class TripsAway(visits: List<TimeEntry>, places: List<AwayPlace>, private val days: LocalDays, private val now: Long, private val minM: Double) {
    private class Night(val date: LocalDate, val stay: TimeEntry, val place: AwayPlace)

    private val byId = places.associateBy { it.id }
    private val stays = visits.filter { it.placeId in byId && it.endMs > it.startMs && it.startMs < now }.sortedBy { it.startMs }
    private fun place(e: TimeEntry) = byId.getValue(e.placeId!!)
    private fun far(a: AwayPlace, b: AwayPlace) = Geo.distanceM(a.lat, a.lon, b.lat, b.lon)

    /** Where you were for most of the time from midnight to 5 am, for every night that's known. Each is dated by the evening. */
    private val nights: List<Night> = buildList {
        if (stays.isEmpty()) return@buildList
        var d = days.date(stays.first().startMs)
        val last = days.date(now)
        var i = 0
        while (d < last || d == last && days.at(d, UNTIL) <= now) {
            val from = days.startOf(d); val to = days.at(d, UNTIL)
            // Visits barely overlap, so one that ended well before this night is done with.
            while (i < stays.size && stays[i].endMs <= from) i++
            val best = generateSequence(i) { it + 1 }.takeWhile { it < stays.size && stays[it].startMs < to }.map { stays[it] }
                .map { it to minOf(it.endMs, to) - maxOf(it.startMs, from) }.filter { it.second >= 3_600_000L }.maxByOrNull { it.second }
            if (best != null) add(Night(d.minusDays(1), best.first, place(best.first)))
            d = d.plusDays(1)
        }
    }

    /**
     * Where home was, for each known night. Mostly it's wherever you slept most in the two months
     * either side, so moving house doesn't turn into one endless trip. On a long tour, where nowhere
     * is slept in most, it's the home before it and the one after.
     */
    private val homes: List<List<AwayPlace>> = run {
        val counts = HashMap<Long, Int>()
        var lo = 0; var hi = 0
        val usual = nights.map { n ->
            while (hi < nights.size && nights[hi].date <= n.date.plusDays(WINDOW)) counts.merge(nights[hi++].place.id, 1, Int::plus)
            while (nights[lo].date < n.date.minusDays(WINDOW)) counts.merge(nights[lo++].place.id, -1, Int::plus)
            val top = counts.maxByOrNull { it.value }!!
            val main = byId[top.key]?.takeIf { top.value >= MIN_HOME_NIGHTS && top.value * 100 >= (hi - lo) * 60 }
            main to counts.filter { it.value >= 10 }.keys.mapNotNull { byId[it] }.filter { it.isHome }
        }
        val before = arrayOfNulls<AwayPlace>(nights.size); val after = arrayOfNulls<AwayPlace>(nights.size)
        for (i in nights.indices) before[i] = usual[i].first ?: before.getOrNull(i - 1)
        for (i in nights.indices.reversed()) after[i] = usual[i].first ?: after.getOrNull(i + 1)
        // Not enough nights yet to go by: where you've said home is, or else where you've slept most.
        val labelled = places.filter { it.isHome }.ifEmpty { listOfNotNull(nights.groupBy { it.place }.maxByOrNull { it.value.size }?.takeIf { it.value.size * 2 > nights.size }?.key) }
        nights.indices.map { i -> (listOfNotNull(before[i], after[i]).ifEmpty { labelled } + usual[i].second).distinct() }
    }

    private val away: List<Boolean> = nights.mapIndexed { i, n -> homes[i].isNotEmpty() && homes[i].all { far(it, n.place) >= minM } }
    private val homeCountry: String? = nights.filterIndexed { i, _ -> !away[i] }.mapNotNull { it.place.country?.takeIf(String::isNotBlank) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key

    private fun isHome(e: TimeEntry, homes: List<AwayPlace>) = homes.any { it.id == e.placeId || far(it, place(e)) <= AT_HOME_M }

    /** Every trip away, the latest first, with your [edits] made to it. */
    fun trips(edits: List<AwayEdit> = emptyList()): List<TripAway> {
        val found = ArrayList<Pair<Span, Boolean>>()
        var i = 0
        while (i < nights.size) {
            if (!away[i]) { i++; continue }
            var j = i
            // Nights nobody knows about, on a plane or with the phone off, don't end a trip.
            while (j + 1 < nights.size && away[j + 1] && ChronoUnit.DAYS.between(nights[j].date, nights[j + 1].date) <= MAX_UNKNOWN) j++
            found += extent(i, j)
            i = j + 1
        }
        val yours = edits.filter { it.dates && !it.hidden }
        val kept = found.filter { (s, _) -> edits.none { (it.hidden || it.dates) && same(it.span, s) } }.toMutableList()
        val all = kept.map { (s, going) -> Triple(s, going, edits.filter { !it.hidden && !it.dates && same(it.span, s) }.maxByOrNull { overlap(it.span, s) }) } +
            yours.map { Triple(it.span, false, it) }
        return all.map { (s, going, edit) -> describe(s, going, edit) }.sortedByDescending { it.span.startMs }
    }

    private fun overlap(a: Span, b: Span) = minOf(a.endMs, b.endMs) - maxOf(a.startMs, b.startMs)
    private fun same(a: Span, b: Span) = overlap(a, b) * 2 >= minOf(a.ms, b.ms)

    /** From leaving home to being back. Where that wasn't recorded, from the first of it that was. */
    private fun extent(i: Int, j: Int): Pair<Span, Boolean> {
        val first = nights[i]; val last = nights[j]
        val left = stays.lastOrNull { it.endMs <= first.stay.startMs + SEAM_MS && isHome(it, homes[i]) }?.endMs
            ?.takeIf { it >= days.startOf(first.date.minusDays(2)) }
        val back = stays.firstOrNull { it.startMs >= last.stay.endMs - SEAM_MS && isHome(it, homes[j]) }?.startMs
        val going = back == null && j == nights.lastIndex && last.date >= days.date(now).minusDays(2)
        val start = left ?: first.stay.startMs
        val end = back?.takeIf { it <= days.startOf(last.date.plusDays(4)) } ?: if (going) now else last.stay.endMs
        return Span(start, maxOf(end, start + 1)) to going
    }

    private fun describe(s: Span, going: Boolean, edit: AwayEdit?): TripAway {
        val start = days.date(s.startMs); val end = days.date(s.endMs)
        val during = nights.withIndex().filter { it.value.date >= start && it.value.date < maxOf(end, start.plusDays(1)) }
        val homes = during.firstOrNull()?.let { homes[it.index] } ?: this.homes.lastOrNull().orEmpty()
        val slept = ArrayList<Slept>()
        for ((k, n) in during) {
            if (!away[k] && isHome(n.stay, homes)) continue
            val last = slept.lastOrNull()
            if (last != null && last.label == n.place.label && last.to == n.date) slept[slept.lastIndex] = last.copy(nights = last.nights + 1)
            else slept += Slept(n.place.label, n.date, 1, n.place.id, n.place.lat, n.place.lon)
        }
        val been = stays.filter { it.startMs < s.endMs && it.endMs > s.startMs && !isHome(it, homes) }.map(::place).distinct()
        val countries = been.mapNotNull { it.country?.takeIf(String::isNotBlank) }.toSet() - setOfNotNull(homeCountry)
        return TripAway(s, start, end, edit?.name ?: name(slept, countries, been), slept, been.map { it.id }.toSet(),
            been.mapNotNull { it.town?.takeIf(String::isNotBlank) }.toSet(), countries,
            been.maxOfOrNull { p -> homes.minOfOrNull { far(it, p) } ?: 0.0 } ?: 0.0, going, edit)
    }

    /** "Japan", or for a trip at home "Taupō", or "Taupō and Rotorua". */
    private fun name(slept: List<Slept>, countries: Set<String>, been: List<AwayPlace>): String {
        if (countries.isNotEmpty()) {
            // The countries you slept in, in order; one you only drove through isn't what the trip was to.
            val nightsIn = slept.mapNotNull { byId[it.placeId]?.country }.filter { it in countries }.distinct()
            return listed(nightsIn.ifEmpty { countries.toList() })
        }
        val towns = slept.groupBy { it.label }.mapValues { (_, v) -> v.sumOf { it.nights } }
        val top = towns.maxByOrNull { it.value } ?: return been.firstOrNull()?.label ?: "Away"
        return if (top.value * 2 > towns.values.sum()) top.key else listed(towns.keys.toList())
    }

    private fun listed(names: List<String>) = when (names.size) {
        1 -> names[0]
        2 -> "${names[0]} and ${names[1]}"
        3 -> "${names[0]}, ${names[1]} and ${names[2]}"
        else -> "${names[0]}, ${names[1]} and ${names.size - 2} more"
    }

    /** The exact times for dates you pick: when you left home on the first and got back on the last, if that's known. */
    fun between(start: LocalDate, end: LocalDate): Span {
        fun on(d: LocalDate) = Span(days.startOf(d), days.startOf(d.plusDays(1)))
        val near = nights.indices.minByOrNull { kotlin.math.abs(ChronoUnit.DAYS.between(nights[it].date, start)) }?.let { homes[it] }.orEmpty()
        val home = stays.filter { isHome(it, near) }
        val left = on(start).let { d -> home.lastOrNull { it.endMs in d.startMs until d.endMs }?.endMs ?: d.startMs }
        val back = on(end).let { d -> home.firstOrNull { it.startMs in d.startMs until d.endMs && it.startMs > left }?.startMs ?: (d.endMs - 1) }
        return Span(left, maxOf(minOf(back, now), left + 1))
    }

    companion object {
        const val DEFAULT_KM = 50
        private val UNTIL = LocalTime.of(5, 0)
        private const val WINDOW = 60L
        private const val MIN_HOME_NIGHTS = 40
        private const val MAX_UNKNOWN = 7L
        private const val AT_HOME_M = 1_000.0
        private const val SEAM_MS = 5 * 60_000L

        /** One day of a trip in a line: "Flew, 3 places in Tokyo, walked 14.2 km". Null when nothing was recorded. */
        fun dayLine(from: Long, to: Long, visits: List<TimeEntry>, trips: List<TripInfo>, places: Map<Long, AwayPlace>): String? {
            fun share(t: TripInfo) = (minOf(t.endMs, to) - maxOf(t.startMs, from)).coerceAtLeast(0).toDouble() / (t.endMs - t.startMs).coerceAtLeast(1) * t.distanceM
            val moved = trips.filter { it.endMs > from && it.startMs < to }.groupBy { it.mode }.mapValues { (_, v) -> v.sumOf(::share) }
            val been = visits.filter { it.placeId != null && it.endMs > from && it.startMs < to }.mapNotNull { places[it.placeId] }.distinct()
            val town = been.mapNotNull { it.town?.takeIf(String::isNotBlank) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            val km = { m: Double -> if (m >= 100_000) "%,.0f km".format(m / 1000) else "%.1f km".format(m / 1000) }
            return listOfNotNull(
                "flew".takeIf { (moved[TravelMode.FLYING] ?: 0.0) > 0 },
                if (been.isEmpty()) null else (if (been.size == 1) been[0].name else "${been.size} places") + (town?.takeIf { been.size > 1 }?.let { " in $it" } ?: ""),
                ((moved[TravelMode.WALKING] ?: 0.0) + (moved[TravelMode.RUNNING] ?: 0.0)).takeIf { it >= 1_000 }?.let { "walked ${km(it)}" },
                moved.filterKeys { it in RIDES }.maxByOrNull { it.value }?.takeIf { it.value >= 5_000 }?.let { "${RIDES[it.key]} ${km(it.value)}" },
            ).takeIf { it.isNotEmpty() }?.joinToString(", ")?.replaceFirstChar { it.uppercase() }
        }

        private val RIDES = mapOf(TravelMode.DRIVING to "drove", TravelMode.TRAIN to "train", TravelMode.BUS to "bus", TravelMode.CYCLING to "cycled", TravelMode.BOAT to "boat")
    }
}
