package app.lifedata.core

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class HomeWorkTest {
    private val days = LocalDays(ZoneOffset.UTC)
    private val tue = LocalDate.of(2026, 12, 22)
    private fun t(h: Int, m: Int = 0, d: LocalDate = tue) = days.startOf(d) + (h * 60 + m) * 60_000L
    private val tree = CategoryTree(CategoryTree.DEFAULTS)
    private val hours = WorkHours()
    private val hour = 3_600_000L
    private fun home(a: Long, b: Long) = TimeEntry(a, b, CategoryTree.HOME_ID, 1)
    private fun work(a: Long, b: Long) = TimeEntry(a, b, CategoryTree.WORK_ID, 2)
    private fun day(from: Int, to: Int) = listOf(HomeWorkDay(tue, from * 60, to * 60))
    private fun split(entries: List<TimeEntry>, worked: List<HomeWorkDay>, asleep: List<Asleep> = emptyList()) = HomeWork.split(entries, HomeWork.spans(worked, days, asleep), tree)

    @Test fun `only time at home and awake counts, and nothing is lost`() {
        val entries = listOf(home(t(0), t(12)), TimeEntry(t(12), t(13), CategoryTree.TRAVEL_ID, null), home(t(13), t(24)))
        val s = split(entries, day(9, 17), listOf(Asleep(t(8), t(10), t(10))))
        assertEquals(listOf(t(10) to t(12), t(13) to t(17)), s.filter { it.categoryId == HomeWork.ID }.map { it.startMs to it.endMs })
        assertEquals(entries.sumOf { it.endMs - it.startMs }, s.sumOf { it.endMs - it.startMs })
        val totals = Rollups(HomeWork.tree(tree), days).totals(s, tue, Period.DAY).associate { it.category.id to it.ms }
        assertEquals(6 * hour, totals[CategoryTree.WORK_ID]); assertEquals(17 * hour, totals[CategoryTree.HOME_ID])
    }

    @Test fun `office time stays office time`() {
        val s = split(listOf(home(t(0), t(8)), work(t(9), t(12)), home(t(13), t(24))), day(9, 17))
        assertEquals(4 * hour, s.filter { it.categoryId == HomeWork.ID }.sumOf { it.endMs - it.startMs })
        assertEquals(3 * hour, s.filter { it.categoryId == CategoryTree.WORK_ID }.sumOf { it.endMs - it.startMs })
        assertEquals(mapOf(tue to listOf(Span(t(13), t(17)))), HomeWork.byDay(s, days))
    }

    @Test fun `the usual hours are filled in, or from when you got home`() {
        fun suggest(vararg e: TimeEntry) = HomeWork.suggest(e.toList(), emptyList(), hours, tue, days, tree)
        assertEquals(HomeWorkDay(tue, 510, 1020), suggest(home(t(0), t(24)))!!.day)
        val split = suggest(home(t(0), t(9)), work(t(9, 30), t(12)), home(t(12, 40), t(24)))!!
        assertEquals(HomeWorkDay(tue, 12 * 60 + 40, 1020), split.day)
        assertEquals(4 * hour + 20 * 60_000, split.homeMs); assertEquals(2 * hour + 30 * 60_000, split.workMs)
        assertEquals(510, suggest(home(t(0), t(12)), work(t(13), t(17)))!!.day.startMin)
        assertNull(suggest(home(t(0), t(9)), work(t(9, 30), t(16, 30)), home(t(16, 45), t(24))))
    }

    @Test fun `past days are listed until you've answered, without weekends or today`() {
        val entries = (0L..9L).map { val d = tue.minusDays(it); home(t(0, 0, d), t(24, 0, d)) }
        val open = HomeWork.unanswered(entries, emptyList(), hours, setOf(tue.minusDays(1)), tue, days, tree).map { it.day.date }
        assertEquals(listOf(4L, 5, 6, 7, 8).map { tue.minusDays(it) }, open)
    }

    @Test fun `asks in the morning, and again when you come home from work`() {
        fun ask(now: Long, said: HomeWork.Said?, vararg e: TimeEntry) = HomeWork.question(e.toList(), hours, said, now, days, tree)
        val morning = home(t(0), t(9))
        assertNull(ask(t(8, 40), null, home(t(0), t(8, 40))))
        assertEquals(HomeWork.Question(HomeWorkDay(tue, 510, 1020), false), ask(t(9), null, morning))
        val no = HomeWork.Said(false, t(9)); val yes = HomeWork.Said(true, t(9))
        assertNull(ask(t(10), no, home(t(0), t(10))))
        val office = arrayOf(morning, work(t(9, 30), t(12)), home(t(12, 30), t(13)))
        assertEquals(HomeWork.Question(HomeWorkDay(tue, 750, 1020), true), ask(t(13), no, *office))
        assertNull(ask(t(13), yes, *office)); assertNull(ask(t(13), HomeWork.Said(false, t(12, 45)), *office))
        assertNull(ask(t(16, 30), null, home(t(0), t(16, 30))))
        assertNull(HomeWork.question(listOf(home(t(0, 0, tue.plusDays(4)), t(10, 0, tue.plusDays(4)))), hours, null, t(10, 0, tue.plusDays(4)), days, tree))
    }

    @Test fun `the timesheet has the days from home and both parts of a split day`() {
        val week = PeriodRange(LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 28)); val wed = tue.plusDays(1)
        val site = Timesheet.of(listOf(Timesheet.Stay(Span(t(8), t(12))) { hour }), week, days, true)
        val rows = Timesheet.withHome(site, mapOf(tue to listOf(Span(t(13), t(17))), wed to listOf(Span(t(9, 0, wed), t(17, 0, wed)))), week, days)
        assertEquals(listOf(480, 480), rows.map { it.totalMin }); assertEquals(listOf(240, 480), rows.map { it.homeMin })
        assertEquals(LocalTime.of(8, 0) to LocalTime.of(17, 0), rows[0].inAt to rows[0].outAt)
        assertEquals(180, rows[0].awayMin); assertEquals(listOf(false, true), rows.map { it.onlyHome })
        assertContains(Timesheet.csv(rows, null).lines()[0], "off site,from home,total")
        assertFalse("from home" in Timesheet.csv(site, null))
    }

    @Test fun `goals for work count it, and visits aren't doubled`() {
        val entries = listOf(home(t(0), t(24)))
        val counted = split(entries, day(9, 17)); val shown = HomeWork.tree(tree); val range = t(0) to t(24)
        assertEquals(8.0, Goals.progress(Goal(1, GoalKind.TIME, 40.0, CategoryTree.WORK_ID), entries, emptyList(), shown, range, counted).value, 1e-9)
        assertEquals(1.0, Goals.progress(Goal(2, GoalKind.VISITS, 5.0, CategoryTree.HOME_ID), entries, emptyList(), shown, range, counted).value, 1e-9)
        assertContains(DayGlance(entries, emptyList(), mapOf(1L to "Home"), shown, days, t(24), counted).headline(tue).orEmpty(), "8h 00m working from home")
        val engine = InsightEngine(entries, mapOf(1L to "Home"), emptyMap(), shown, days, t(24) - 1, counted = counted)
        assertContains(engine.ask("How much time at work this month?").let { it.headline + it }, "8h")
    }
}
