package app.lifedata.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TripsAwayTest {
    private val zone = ZoneId.of("Pacific/Auckland")
    private val days = LocalDays(zone)
    private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private fun d(month: Int, day: Int, year: Int = 2026) = LocalDate.of(year, month, day)

    private fun place(id: Long, name: String, town: String?, lat: Double, country: String = "New Zealand", home: Boolean = false) = AwayPlace(id, name, town, country, lat, 175.0, home)
    private val home = place(1, "Home", "Homeville", -40.0, home = true)
    private val work = place(2, "Work", "Homeville", -40.02)
    private val motel = place(3, "Lake Motel", "Lakeside", -41.0)
    private val bach = place(4, "Bach", "Riverside", -41.5)
    private val near = place(5, "Friend", "Nextdoor", -40.2) // 22 km
    private val hotel = place(6, "Hotel", "Tokyo", 35.6, "Japan")
    private val inn = place(7, "Inn", "Kyoto", 35.0, "Japan")
    private val cafe = place(8, "Cafe", "Lakeside", -41.01)
    private val newHome = place(9, "New house", "Farville", -43.0)
    private val all = listOf(home, work, motel, bach, near, hotel, inn, cafe, newHome)

    /** Sleeps somewhere each night from [from]: there from 6 pm to 8 am. Null is a night nothing was recorded. */
    private fun nights(from: LocalDate, where: List<AwayPlace?>) = where.mapIndexedNotNull { i, p -> p?.let { from.plusDays(i.toLong()).let { d -> TimeEntry(at(d, 18), at(d.plusDays(1), 8), 1, it.id) } } }
    private fun of(v: List<TimeEntry>, now: Long = at(d(12, 1), 12), km: Double = 50.0) = TripsAway(v, all, days, now, km * 1000)

    @Test fun `nights away become a trip from leaving home to getting back`() {
        val where = List(10) { home } + List(3) { motel } + List(10) { home }
        val v = nights(d(7, 7), where) + TimeEntry(at(d(7, 18), 12), at(d(7, 18), 13), 5, cafe.id)
        val t = of(v).trips().single()
        assertEquals(Span(at(d(7, 17), 8), at(d(7, 20), 18)), t.span)
        assertEquals(listOf("Lakeside", d(7, 17), d(7, 20), 3), listOf(t.name, t.start, t.end, t.nights))
        assertEquals(listOf(Slept("Lakeside", d(7, 17), 3, motel.id, motel.lat, motel.lon)), t.slept)
        assertEquals(setOf(motel.id, cafe.id), t.placeIds)
        assertEquals(112.0, t.furthestM / 1000, 2.0)
        assertFalse(t.ongoing)
    }

    @Test fun `the distance decides what's away`() {
        val v = nights(d(7, 7), List(10) { home } + List(2) { near } + List(10) { home })
        assertEquals(0, of(v).trips().size)
        assertEquals("Nextdoor", of(v, km = 20.0).trips().single().name)
    }

    @Test fun `a trip overseas is named for the country, and a night in the air doesn't end it`() {
        val where = List(20) { home } + listOf(null) + List(5) { hotel } + listOf(null) + List(4) { inn } + listOf(null) + List(20) { home }
        val t = of(nights(d(9, 1), where)).trips().single()
        assertEquals("Japan", t.name)
        assertEquals(setOf("Japan"), t.countries)
        assertEquals(listOf("Tokyo" to 5, "Kyoto" to 4), t.slept.map { it.label to it.nights })
        assertEquals(d(9, 21) to d(10, 3), t.start to t.end)
        assertEquals(12, t.nights)
    }

    @Test fun `a tour with no main town is named for the first two`() {
        val t = of(nights(d(4, 1), List(5) { home } + listOf(motel, motel, bach, bach) + List(5) { home })).trips().single()
        assertEquals("Lakeside and Riverside", t.name)
    }

    @Test fun `moving house isn't a trip away, and a weekend from the new house is`() {
        // Nobody told LifeData about the new house: it's only where most nights are.
        val where = List(120) { home } + List(100) { newHome } + List(2) { motel } + List(60) { newHome }
        val t = of(nights(d(1, 1), where)).trips()
        assertEquals(listOf("Lakeside"), t.map { it.name })
        assertEquals(222.0, t[0].furthestM / 1000, 3.0)
    }

    @Test fun `a long tour that never settles is one trip`() {
        val tour = (0 until 150).map { if (it % 20 < 10) hotel else if (it % 20 < 15) inn else motel }
        val v = nights(d(1, 1, 2025), List(100) { home } + tour + List(100) { home })
        val t = of(v).trips().single()
        assertEquals(150, t.nights)
        assertEquals(150, t.nightsIn(2025))
    }

    @Test fun `still away is a trip that hasn't ended`() {
        val v = nights(d(11, 1), List(28) { home } + List(2) { motel })
        val t = of(v).trips().single()
        assertTrue(t.ongoing)
        assertEquals(2, t.nights)
        assertEquals(d(12, 1), t.end)
    }

    @Test fun `nights are split between the years a trip crosses`() {
        val v = nights(d(12, 1, 2025), List(28) { home } + List(6) { motel } + List(10) { home })
        val t = of(v).trips().single()
        assertEquals(listOf(3, 3), listOf(t.nightsIn(2025), t.nightsIn(2026)))
    }

    @Test fun `your name, your dates and not a trip away all stick`() {
        val v = nights(d(7, 1), List(10) { home } + List(3) { motel } + List(10) { home } + List(2) { bach } + List(10) { home })
        val ta = of(v); val (river, lake) = ta.trips()
        assertEquals("Fishing", ta.trips(listOf(AwayEdit(1, lake.span, name = "Fishing"))).last().name)
        assertEquals(listOf("Riverside"), ta.trips(listOf(AwayEdit(1, lake.span, hidden = true))).map { it.name })
        val longer = ta.between(d(7, 10), d(7, 14))
        assertEquals(Span(at(d(7, 10), 8), at(d(7, 14), 18)), longer, "when you left home, and when you got back")
        val changed = ta.trips(listOf(AwayEdit(1, longer, name = "Lake", dates = true)))
        assertEquals(listOf(river.span, longer), changed.map { it.span })
        assertEquals(listOf(4, 3), listOf(changed[1].nights, changed[1].slept.sumOf { it.nights }))
    }

    @Test fun `with nothing to go by there are no trips`() {
        assertEquals(emptyList(), of(emptyList()).trips())
        assertEquals(emptyList(), TripsAway(nights(d(7, 1), listOf(work, motel, bach, near)), all.map { it.copy(isHome = false) }, days, at(d(12, 1), 0), 50_000.0).trips())
    }

    @Test fun `a day of a trip reads as one line`() {
        val day = d(10, 4); val from = days.startOf(day); val to = days.startOf(day.plusDays(1))
        val places = all.associateBy { it.id }
        val v = listOf(TimeEntry(at(day, 15), at(day.plusDays(1), 8), 1, hotel.id), TimeEntry(at(day, 13), at(day, 14), 1, 10))
        val more = places + (10L to hotel.copy(id = 10, name = "Noodles"))
        val trips = listOf(TripInfo(at(day, 1), at(day, 12), 8_830_000.0, TravelMode.FLYING), TripInfo(at(day, 14), at(day, 15), 4_200.0, TravelMode.WALKING))
        assertEquals("Flew, 2 places in Tokyo, walked 4.2 km", TripsAway.dayLine(from, to, v, trips, more))
        assertNull(TripsAway.dayLine(from, to, emptyList(), emptyList(), more))
        assertEquals("Hotel", TripsAway.dayLine(at(day.plusDays(1), 0), at(day.plusDays(2), 0), v, trips, more))
    }

    // ---- How well recording went ------------------------------------------------------------------

    @Test fun `each day is the part of it that was recorded`() {
        val now = at(d(12, 23), 6)
        val r = Recorded.byDay(listOf(Span(at(d(12, 21), 18), at(d(12, 22), 6))), days, 28, firstMs = at(d(12, 20), 12), now = now)
        assertEquals(listOf(20, 21, 22, 23), r.map { it.date.dayOfMonth })
        assertEquals(listOf(12, 24, 24, 6), r.map { (it.wholeMs / 3_600_000L).toInt() })
        assertEquals(listOf(1.0, 0.75, 0.75, 1.0), r.map { it.fraction })
    }

    @Test fun `GPS time is the stretches with fixes close together`() {
        val s = 1_000L
        val fixes = listOf(0L, 15 * s, 30 * s, 100 * s, 1_000 * s, 1_900 * s, 1_915 * s)
        assertEquals(listOf(Span(0, 100 * s), Span(1_900 * s, 1_915 * s)), Recorded.gpsFrom(fixes))
        assertEquals(listOf(115 * s), Recorded.perDay(Recorded.gpsFrom(fixes), LocalDays(ZoneId.of("UTC")), listOf(LocalDateTime.of(1970, 1, 1, 0, 0).toLocalDate())))
    }
}
