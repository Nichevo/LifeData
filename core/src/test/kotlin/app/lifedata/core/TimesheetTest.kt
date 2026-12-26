package app.lifedata.core

import app.lifedata.core.Timesheet.Stay
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TimesheetTest {
    private val days = LocalDays(ZoneOffset.UTC)
    private val mon = LocalDate.of(2026, 12, 14)
    private fun t(h: Int, m: Int = 0) = days.startOf(mon) + (h * 60 + m) * 60_000L
    private val week = PeriodRange(mon, mon.plusDays(7))
    private fun stay(a: Long, b: Long, desk: Long? = 0) = Stay(Span(a, b)) { desk }
    private val lunch = listOf(stay(t(8, 2), t(12, 1), 2 * 3_600_000L), stay(t(12, 53), t(16, 35), 3 * 3_600_000L))

    @Test fun `time off site is left out, unless you want it in`() {
        val r = Timesheet.of(lunch, week, days, leaveOut = true).single()
        assertEquals(LocalTime.of(8, 2) to LocalTime.of(16, 35), r.inAt to r.outAt)
        assertEquals(52, r.offSiteMin); assertEquals(8 * 60 + 33 - 52, r.totalMin); assertEquals(300, r.deskMin); assertEquals(r.totalMin, r.deskMin!! + r.awayMin!!)
        assertEquals(8 * 60 + 33, Timesheet.of(lunch, week, days, leaveOut = false).single().totalMin)
    }

    @Test fun `rounded figures still add up`() {
        val r = Timesheet.of(lunch, week, days, leaveOut = true, stepMin = 15).single()
        assertEquals(LocalTime.of(8, 0) to LocalTime.of(16, 30), r.inAt to r.outAt)
        assertEquals(45, r.offSiteMin); assertEquals(8 * 60 + 30 - 45, r.totalMin)
    }

    @Test fun `a night shift is cut at midnight`() {
        val rows = Timesheet.of(listOf(stay(t(22), t(30))), week, days, true)
        assertEquals(listOf(120, 360), rows.map { it.totalMin }); assertEquals(LocalTime.MIDNIGHT, rows[0].outAt); assertEquals(LocalTime.MIDNIGHT, rows[1].inAt)
    }

    @Test fun `still there, and days with nothing to tell the desk from`() {
        val r = Timesheet.of(listOf(stay(t(8), t(10), null)), week, days, true, now = t(10)).single()
        assertNull(r.outAt); assertNull(r.deskMin); assertNull(r.awayMin); assertEquals(120, r.totalMin)
    }

    @Test fun `the day the clocks change has the hours you were there`() {
        val nz = LocalDays(ZoneId.of("Pacific/Auckland")); val d = LocalDate.of(2026, 9, 27) // 2 am becomes 3 am
        val from = nz.at(d, LocalTime.of(1, 0)); val to = nz.at(d, LocalTime.of(6, 0))
        val r = Timesheet.of(listOf(stay(from, to)), PeriodRange(d, d.plusDays(1)), nz, true).single()
        assertEquals(LocalTime.of(1, 0) to LocalTime.of(6, 0), r.inAt to r.outAt); assertEquals(240, r.totalMin)
    }

    @Test fun `as a spreadsheet`() = assertEquals(
        "date,day,in,out,\"Desk, 2nd floor\",elsewhere on site,off site,total\n2026-12-14,Monday,08:02,16:35,5:00,2:41,0:52,7:41\n",
        Timesheet.csv(Timesheet.of(lunch, week, days, true), "Desk, 2nd floor"))
}
