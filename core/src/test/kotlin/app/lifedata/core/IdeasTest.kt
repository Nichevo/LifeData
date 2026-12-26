package app.lifedata.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IdeasTest {
    private val zone = ZoneId.of("UTC")
    private val min = 60_000L
    private val hour = 60 * min
    private val monday = LocalDate.of(2026, 12, 14)
    private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private fun at(h: Int, m: Int = 0) = at(monday, h, m)

    // ---- Gaps -----------------------------------------------------------------------------------

    @Test fun `gaps are the holes between what was recorded`() {
        val recorded = listOf(Span(at(0), at(8)), Span(at(8, 5), at(14, 10)), Span(at(17, 40), at(20)))
        assertEquals(listOf(Span(at(14, 10), at(17, 40))), Gaps.of(recorded, at(0), at(20), firstMs = 0))
    }

    @Test fun `nothing is missing from before you began`() {
        assertEquals(emptyList(), Gaps.of(emptyList(), at(0), at(8), firstMs = at(9)))
        assertEquals(listOf(Span(at(7), at(8))), Gaps.of(emptyList(), at(0), at(8), firstMs = at(7)))
    }

    private fun p(h: Int, m: Int, lat: Double) = GeoPoint(at(h, m), lat, 0.0)

    @Test fun `fixes are cut only where the recorder was off and you had moved`() {
        val away = listOf(p(13, 0, 0.0), p(14, 0, 0.0), p(17, 0, 0.05), p(18, 0, 0.05))
        val off = listOf(Span(at(14, 10), at(16, 50)))
        assertEquals(listOf(2, 2), Gaps.split(away, off).map { it.size })
        assertEquals(1, Gaps.split(away, emptyList()).size, "a quiet phone isn't a stopped one")
        assertEquals(1, Gaps.split(away.map { it.copy(lat = 0.0) }, off).size, "still in the same place")
        assertEquals(1, Gaps.split(away, listOf(Span(at(15), at(15, 10)))).size, "only off for a moment")
    }

    // ---- History --------------------------------------------------------------------------------

    @Test fun `history bars end at the period being looked at`() {
        val r = Rollups(CategoryTree(CategoryTree.DEFAULTS), LocalDays(zone))
        val shop = listOf(LocalDate.of(2026, 10, 5), LocalDate.of(2026, 11, 3), LocalDate.of(2026, 11, 20), monday).map { TimeEntry(at(it, 10), at(it, 11), 5, 50) }
        val bars = r.bars(shop, LocalDate.of(2026, 11, 30), Period.MONTH, 3)
        assertEquals(listOf(9, 10, 11), bars.map { it.range.start.monthValue })
        assertEquals(listOf(0L, hour, 2 * hour), bars.map { it.ms })
        assertEquals(listOf(0, 1, 2), bars.map { it.visits })
    }

    @Test fun `stepping goes by whole periods`() {
        val r = Rollups(CategoryTree(CategoryTree.DEFAULTS), LocalDays(zone))
        assertEquals(LocalDate.of(2026, 11, 1), r.step(LocalDate.of(2026, 12, 31), Period.MONTH, -1))
        assertEquals(monday.minusWeeks(2), r.step(monday.plusDays(3), Period.WEEK, -2))
        assertEquals(LocalDate.of(2025, 1, 1), r.step(monday, Period.YEAR, -1))
    }

    private fun names(p: Period, d: LocalDate, today: LocalDate) = Rollups(CategoryTree(CategoryTree.DEFAULTS), LocalDays(zone)).let { PeriodNames(p, it.rangeContaining(d, p), it.rangeContaining(today, p)) }

    @Test fun `periods are named as you'd say them`() {
        val today = LocalDate.of(2026, 12, 22)
        val nov = names(Period.MONTH, LocalDate.of(2026, 11, 9), today)
        assertEquals(listOf("November 2026", "Last month", "in November 2026", "the same days of October", "October"), listOf(nov.title, nov.ago, nov.during, nov.comparedWith, nov.previous))
        val now = names(Period.WEEK, today, today)
        assertEquals(listOf("21 to 27 December 2026", "This week", "this week", "the same point last week", "last week"), listOf(now.title, now.ago, now.during, now.comparedWith, now.previous))
        assertEquals("29 Dec 2025 to 4 Jan 2026", names(Period.WEEK, LocalDate.of(2026, 1, 1), today).title)
        assertEquals("3 weeks ago", names(Period.WEEK, today.minusWeeks(3), today).ago)
        assertEquals("the same days of 2024", names(Period.YEAR, LocalDate.of(2025, 5, 5), today).comparedWith)
    }

    @Test fun `a month that was longer isn't counted as a change`() {
        val r = Rollups(CategoryTree(CategoryTree.DEFAULTS), LocalDays(zone))
        val e = listOf(TimeEntry(at(LocalDate.of(2026, 10, 1), 0), at(LocalDate.of(2026, 10, 31), 10), 1, 1), TimeEntry(at(LocalDate.of(2026, 10, 31), 10), at(LocalDate.of(2026, 10, 31), 12), 5, 50),
            TimeEntry(at(LocalDate.of(2026, 10, 31), 12), at(LocalDate.of(2026, 12, 1), 0), 1, 1))
        val t = r.totals(e, LocalDate.of(2026, 11, 5), Period.MONTH, upToMs = at(12)).first { it.category.id == 5L }
        assertEquals(2 * hour, t.previousMs); assertEquals(0L, t.deltaMs)
    }

    // ---- Routes ---------------------------------------------------------------------------------

    /** Home to work on [days] weekdays, leaving at 8:00 and taking [mins] each time. */
    private fun commutes(mins: List<Int>): Pair<List<TimeEntry>, List<TripInfo>> {
        val visits = mutableListOf<TimeEntry>(); val trips = mutableListOf<TripInfo>()
        mins.forEachIndexed { i, m ->
            val d = monday.plusDays(i / 5 * 7L + i % 5)
            visits += TimeEntry(at(d, 0), at(d, 8), 1, 1)
            trips += TripInfo(at(d, 8), at(d, 8, m), 6_000.0, if (i == 0) TravelMode.BUS else TravelMode.DRIVING)
            visits += TimeEntry(at(d, 8, m), at(d, 17), 2, 2)
        }
        return visits to trips
    }

    private fun routes(v: List<TimeEntry>, t: List<TripInfo>) = Routes.of(
        Journeys.of(v.mapIndexed { i, e -> JourneyStay(i + 1L, Span(e.startMs, e.endMs), e.placeId!!, couldBeWait = false) }, t.map { JourneyLeg(Span(it.startMs, it.endMs), it.mode, it.distanceM) }),
        0, LocalDays(zone))

    @Test fun `repeated trips become a route with usual, best and worst times`() {
        val (v, t) = commutes(listOf(16, 15, 34, 13, 17, 16, 18))
        val r = routes(v, t).single()
        assertEquals(1L to 2L, r.fromId to r.toId)
        assertEquals(listOf(16 * min, 13 * min, 34 * min), listOf(r.usualMs, r.bestMs, r.worstMs))
        assertEquals(TravelMode.DRIVING, r.mode)
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY), r.byWeekday.keys)
        assertEquals(listOf(8 * 60 to 16 * min), r.byDeparture)
    }

    @Test fun `a few trips, loops and trips to nowhere aren't routes`() {
        val (v, t) = commutes(listOf(16, 15, 14))
        assertEquals(emptyList(), routes(v, t))
        val loop = (0..5).flatMap { listOf(TimeEntry(at(monday.plusDays(it.toLong()), 0), at(monday.plusDays(it.toLong()), 8), 1, 1), TimeEntry(at(monday.plusDays(it.toLong()), 9), at(monday.plusDays(it.toLong()), 20), 1, 1)) }
        assertEquals(emptyList(), routes(loop, (0..5).map { TripInfo(at(monday.plusDays(it.toLong()), 8), at(monday.plusDays(it.toLong()), 9), 4_000.0, TravelMode.WALKING) }))
        assertEquals(emptyList(), routes(emptyList(), commutes(List(6) { 15 }).second))
    }

    // ---- Needs a look ---------------------------------------------------------------------------

    @Test fun `trips that don't fit their type are doubted`() {
        assertEquals("fast for a walk", NeedsALook.doubt(9_400.0, 31 * min, TravelMode.WALKING))
        assertEquals(listOf(TravelMode.DRIVING, TravelMode.CYCLING), NeedsALook.likely(9_400.0, 31 * min, TravelMode.WALKING))
        assertNull(NeedsALook.doubt(4_000.0, 50 * min, TravelMode.WALKING))
        assertNull(NeedsALook.doubt(6_000.0, 15 * min, TravelMode.DRIVING))
        assertTrue(NeedsALook.doubt(2_000.0, 40 * min, TravelMode.DRIVING) != null)
        assertTrue(NeedsALook.doubt(2_000.0, 40 * min, TravelMode.UNKNOWN) != null)
        assertNull(NeedsALook.doubt(100.0, 40 * min, TravelMode.UNKNOWN), "too short to matter")
    }

    @Test fun `a place's name can give its category away`() {
        assertEquals(5, NeedsALook.categoryFor("Riverside Garden Centre"))
        assertEquals(4, NeedsALook.categoryFor("Community Hall"))
        assertNull(NeedsALook.categoryFor("12 Example Street"))
    }

    // ---- Backups and export ---------------------------------------------------------------------

    @Test fun `a week of days and half a year of months are kept`() {
        val days = (0L..9).map { BackupPlan.dayName(monday.minusDays(it)) }
        val months = (0L..7).map { BackupPlan.monthName(monday.minusMonths(it)) }
        val gone = BackupPlan.expired(days + months + "my own copy.ldbak" + "lifedata-backup.ldbak")
        assertEquals((days.drop(7) + months.drop(6)).toSet(), gone.toSet())
    }

    @Test fun `old backups stay when nothing newer has been made`() {
        assertEquals(emptyList(), BackupPlan.expired(listOf(BackupPlan.dayName(monday.minusYears(1)), BackupPlan.monthName(monday.minusYears(2)))))
    }

    @Test fun `notes are exported, however they're written`() {
        val row = ExportRow("visit", 0, hour, "Cafe", "Other", null, null, null, null, note = "Said \"hi\", then\nleft")
        assertTrue(Exporters.csv(listOf(row)).trimEnd().endsWith("\"Said \"\"hi\"\", then\nleft\""))
        assertTrue(Exporters.csv(listOf(row)).lineSequence().first().endsWith(",note"))
    }

    // ---- Weekly summary -------------------------------------------------------------------------

    @Test fun `the weekly summary comes on Sunday evening, or as soon after as it can`() {
        val sunday = monday.plusDays(6)
        fun due(d: LocalDate, h: Int, sent: LocalDate? = monday.minusWeeks(1)) = WeeklySummary.due(d.atTime(h, 0), sent?.toString())
        assertNull(due(sunday, 17))
        assertEquals(monday, due(sunday, 18))
        assertEquals(monday, due(sunday.plusDays(1), 7)) // the phone was off all evening
        assertEquals(monday, due(sunday.plusDays(2), 23))
        assertNull(due(sunday.plusDays(3), 9))
        assertNull(due(sunday, 19, sent = monday)); assertNull(due(sunday.plusDays(1), 7, sent = monday))
        assertEquals(monday, due(sunday, 18, sent = null))
    }
}
