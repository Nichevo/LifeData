package app.lifedata.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class InsightEngineTest {
    private val zone = ZoneId.of("Pacific/Auckland")
    private val tree = CategoryTree(CategoryTree.DEFAULTS)
    private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private val HOME = 1L; private val GYM = 10L; private val OFFICE = 20L; private val CAFE = 30L; private val PAK = 40L; private val WOOL = 41L; private val BEACH = 50L
    private val names = mapOf(HOME to "Home", GYM to "Les Mills", OFFICE to "Office", CAFE to "Corner café", PAK to "Pak'nSave", WOOL to "Woolworths", BEACH to "Piha Beach")
    private val towns = mapOf(HOME to "Auckland", GYM to "Auckland", BEACH to "Piha")

    /** A steady routine: home overnight, office weekdays 8-5 with a car commute, gym Mon/Wed/Sat. */
    private fun life(from: LocalDate, to: LocalDate, extra: (LocalDate) -> List<TimeEntry> = { emptyList() }): List<TimeEntry> {
        val out = mutableListOf<TimeEntry>()
        var d = from
        while (!d.isAfter(to)) {
            val wd = d.dayOfWeek.value <= 5
            if (wd) {
                out += TimeEntry(at(d, 0), at(d, 7, 25), 1, HOME)
                out += TimeEntry(at(d, 7, 25), at(d, 7, 50), CategoryTree.TRAVEL_ID, null)
                out += TimeEntry(at(d, 7, 50), at(d, 17, 0), 2, OFFICE)
                out += TimeEntry(at(d, 17, 0), at(d, 17, 25), CategoryTree.TRAVEL_ID, null)
                out += TimeEntry(at(d, 17, 25), at(d.plusDays(1), 0), 1, HOME)
            } else {
                out += TimeEntry(at(d, 0), at(d, 9), 1, HOME)
                out += TimeEntry(at(d, 10), at(d, 11), 8, if (d.dayOfMonth % 3 == 0) WOOL else PAK)
                out += TimeEntry(at(d, 11, 30), at(d.plusDays(1), 0), 1, HOME)
            }
            if (d.dayOfWeek in setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY) && d.isAfter(LocalDate.of(2026, 10, 31)))
                out += TimeEntry(at(d, 18), at(d, 19), 4, GYM)
            out += extra(d)
            d = d.plusDays(1)
        }
        return out
    }

    private fun engine(e: List<TimeEntry>, now: LocalDate) = InsightEngine(e, names, towns, tree, LocalDays(zone), at(now, 15))

    @Test
    fun `new regulars and dropped places`() {
        val e = life(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 12, 12)) { d ->
            if (d.month.value == 10 && d.dayOfWeek == DayOfWeek.TUESDAY) listOf(TimeEntry(at(d, 12), at(d, 12, 40), 3, CAFE)) else emptyList()
        }
        val c = engine(e, LocalDate.of(2026, 12, 12)).monthChanges(YearMonth.of(2026, 11))
        assertEquals("Les Mills", c.newRegulars.first().name)
        assertEquals("Corner café", c.dropped.first().name)
    }

    @Test
    fun `unusual day and new place`() {
        val day = LocalDate.of(2026, 12, 8) // a Tuesday
        val e = life(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 12, 12)).filterNot { it.startMs >= at(day, 17, 25) && it.startMs < at(day.plusDays(1), 0) } +
            listOf(TimeEntry(at(day, 17, 25), at(day, 22), 5, BEACH), TimeEntry(at(day, 22), at(day.plusDays(1), 0), 1, HOME))
        val u = engine(e, LocalDate.of(2026, 12, 12)).unusualDays()
        val hit = u.single { it.date == day }
        assertTrue(hit.awayMs > hit.usualAwayMs + 3 * 3_600_000L)
        assertEquals(listOf("Piha Beach"), hit.newPlaces)
    }

    @Test
    fun `routine starts filling in after a few days`() {
        // Mon 7 to Wed 9 Dec recorded, plus one stray old visit a month earlier (e.g. an import).
        val stray = TimeEntry(at(LocalDate.of(2026, 11, 2), 10), at(LocalDate.of(2026, 11, 2), 11), 3, CAFE)
        val r = engine(life(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 9)) + stray, LocalDate.of(2026, 12, 9)).routine()
        assertEquals(4, r.daysOfData)
        assertEquals(2L, r.grid[0][10]) // Monday 10am: work, from a single Monday
        assertEquals(null, r.grid[4][10]) // no Friday seen yet
        assertNotNull(r.usual.arriveWork)
        assertNotNull(r.commute)
    }

    @Test
    fun `routine finds usual times and commute`() {
        val r = engine(life(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 12, 12)), LocalDate.of(2026, 12, 12)).routine()
        assertEquals(LocalTime.of(7, 25), r.usual.leaveHome)
        assertEquals(LocalTime.of(7, 50), r.usual.arriveWork)
        assertEquals(LocalTime.of(17, 0), r.usual.leaveWork)
        assertNotNull(r.commute); assertEquals(25 * 60_000L, r.commute!!.avgMs)
        assertEquals(2L, r.grid[0][10]) // Monday 10am: work
        assertEquals(1L, r.grid[6][3])  // Sunday 3am: home
        assertTrue(r.split.weekdayAwayMs > r.split.weekendAwayMs)
    }

    @Test
    fun `records, share, year and on this day`() {
        val e = life(LocalDate.of(2025, 12, 1), LocalDate.of(2026, 12, 12)) { d ->
            if (d == LocalDate.of(2025, 12, 13)) listOf(TimeEntry(at(d, 12), at(d, 16), 5, BEACH)) else emptyList()
        }
        val en = engine(e, LocalDate.of(2026, 12, 13))
        val rec = en.records()
        assertEquals("Shopping", rec.streakCategory); assertTrue(rec.streakWeeks >= 50) // a supermarket every weekend
        val share = en.placeShare()!!
        assertEquals("Supermarkets", share.categoryName); assertEquals("Pak'nSave", share.shares.first().name)
        val y = en.year(2026)
        assertEquals("Home", y.topByTime.first().name)
        assertEquals("Les Mills", y.newFavourite)
        val otd = en.onThisDay(LocalDate.of(2026, 12, 13))
        assertTrue(otd.first().lines.any { it.contains("Piha Beach") })
    }

    @Test
    fun `ask questions`() {
        val en = engine(life(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 12)), LocalDate.of(2026, 12, 12))
        val a = en.ask("How often did I go to the gym this year?")
        assertTrue(a.headline.startsWith("12 visits") || a.headline.matches(Regex("\\d+ visits.*")), a.headline)
        assertEquals("201h", en.ask("How much time at the office in March?").headline) // 22 weekdays x 9h10m
        assertTrue(en.ask("When did I last go to Woolworths?").headline.contains("2026"))
        assertTrue(en.ask("How long is my commute?").headline.contains("25m"))
        assertEquals("Pak'nSave", en.ask("Where do I go most on Saturdays?").headline)
    }

    @Test fun `time with nothing recorded isn't time away`() {
        val d = LocalDate.of(2026, 12, 1)
        val e = listOf(
            TimeEntry(at(d, 0), at(d, 8), 1, HOME), TimeEntry(at(d, 9), at(d, 17), 2, OFFICE), TimeEntry(at(d, 18), at(d, 23), 1, HOME),
            // The recorder was off for 20 days.
            TimeEntry(at(d.plusDays(21), 0), at(d.plusDays(21), 8), 1, HOME),
        )
        assertEquals(10 * 3_600_000L, engine(e, d.plusDays(21)).records().longestAwayMs)
    }

    @Test fun `a weekend away still counts in full`() {
        val d = LocalDate.of(2026, 12, 1)
        val e = listOf(TimeEntry(at(d, 0), at(d, 8), 1, HOME), TimeEntry(at(d, 11), at(d.plusDays(2), 10), 7, BEACH), TimeEntry(at(d.plusDays(2), 13), at(d.plusDays(2), 20), 1, HOME))
        assertEquals(53 * 3_600_000L, engine(e, d.plusDays(3)).records().longestAwayMs)
    }

    @Test fun `questions about time count visits that began before the period`() {
        val d = LocalDate.of(2026, 12, 14) // a Monday
        val e = engine(listOf(TimeEntry(at(d.minusDays(1), 18), at(d, 8), 1, HOME), TimeEntry(at(d, 9), at(d, 14), 2, OFFICE)), d)
        assertTrue(e.ask("How much time did I spend at home today").headline.startsWith("8h"), e.ask("How much time did I spend at home today").headline)
    }

    @Test fun `leaving home belongs to the day you left`() {
        val sun = LocalDate.of(2026, 12, 13)
        val e = listOf(
            TimeEntry(at(sun, 18), at(sun.plusDays(1), 7, 30), 1, HOME), TimeEntry(at(sun.plusDays(1), 8), at(sun.plusDays(1), 17), 2, OFFICE),
            TimeEntry(at(sun.plusDays(1), 18), at(sun.plusDays(2), 7, 30), 1, HOME), TimeEntry(at(sun.plusDays(2), 8), at(sun.plusDays(2), 17), 2, OFFICE),
            // Friday evening until Saturday morning isn't a weekday departure.
            TimeEntry(at(sun.plusDays(5), 18), at(sun.plusDays(6), 11), 1, HOME),
            // Still home this Wednesday morning, so not left yet.
            TimeEntry(at(sun.plusDays(9), 18), at(sun.plusDays(10), 10), 1, HOME),
        )
        val now = at(sun.plusDays(10), 10)
        assertEquals(LocalTime.of(7, 30), InsightEngine(e, names, towns, tree, LocalDays(zone), now).routine().usual.leaveHome)
    }
}
