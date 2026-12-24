package app.lifedata.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Where one day ends and the next begins, by the clocks where you were at the time. A day in London
 * stays a London day after you're home in New Zealand, instead of being cut in two at noon.
 */
class LocalDays private constructor(private val first: ZoneId, /** From each time on, a new zone. */ private val changes: List<Pair<Long, ZoneId>>) {
    constructor(zone: ZoneId) : this(zone, emptyList())

    fun zoneAt(ms: Long): ZoneId = changes.lastOrNull { it.first <= ms }?.second ?: first
    fun at(ms: Long): ZonedDateTime = Instant.ofEpochMilli(ms).atZone(zoneAt(ms))

    /**
     * The first moment of [d]. Crossing the date line can bring a date round twice; it's then all one
     * long day, so that days always follow each other with nothing left out or counted twice.
     */
    fun startOf(d: LocalDate): Long {
        if (changes.isEmpty()) return midnight(d, first)
        for (i in changes.indices.reversed()) {
            val from = changes[i].first
            val start = midnight(d, changes[i].second)
            if (start > from) return start
            // Already [d] when you arrived. It began on arrival, unless it already was before.
            if (date(from - 1, if (i == 0) first else changes[i - 1].second) < d) return from
        }
        return midnight(d, first)
    }

    /** The day [ms] counts towards. */
    fun date(ms: Long): LocalDate {
        var d = date(ms, zoneAt(ms))
        if (changes.isNotEmpty()) while (startOf(d) > ms) d = d.minusDays(1)
        return d
    }

    /** When the clocks showed [time] on [d]. */
    fun at(d: LocalDate, time: LocalTime): Long = d.atTime(time).atZone(zoneAt(startOf(d))).toInstant().toEpochMilli()

    override fun equals(other: Any?) = other is LocalDays && first == other.first && changes == other.changes
    override fun hashCode() = 31 * first.hashCode() + changes.hashCode()

    /** A stay, and the time zone of the place, when that's known. */
    data class Stay(val startMs: Long, val endMs: Long, val zone: String?)

    companion object {
        private fun midnight(d: LocalDate, z: ZoneId) = d.atStartOfDay(z).toInstant().toEpochMilli()
        private fun date(ms: Long, z: ZoneId) = Instant.ofEpochMilli(ms).atZone(z).toLocalDate()
        private fun differ(a: ZoneId, b: ZoneId, ms: Long) = a != b && Instant.ofEpochMilli(ms).let { a.rules.getOffset(it) != b.rules.getOffset(it) }

        /** Follows [stays] from zone to zone; a new one starts when you arrive. Since the last of them, it's the [phone]'s. */
        fun of(stays: List<Stay>, phone: ZoneId): LocalDays {
            val zones = HashMap<String, ZoneId?>()
            fun zone(name: String?) = name?.let { zones.getOrPut(it) { runCatching { ZoneId.of(it) }.getOrNull() } }
            val sorted = stays.sortedBy { it.startMs }
            val first = sorted.firstNotNullOfOrNull { zone(it.zone) } ?: return LocalDays(phone)
            val changes = mutableListOf<Pair<Long, ZoneId>>()
            var here = first
            for (s in sorted) {
                val z = zone(s.zone) ?: continue
                if (differ(here, z, s.startMs)) { changes += s.startMs to z; here = z }
            }
            // Places since then whose zone isn't known yet are where the phone is now.
            val since = sorted.getOrNull(sorted.indexOfLast { zone(it.zone) != null } + 1)?.startMs ?: sorted.maxOf { it.endMs }
            if (differ(here, phone, since)) changes += since to phone
            return LocalDays(first, changes)
        }
    }
}
