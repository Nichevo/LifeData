package app.lifedata.core

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class BackupPlanTest {
    private val today = LocalDate.parse("2026-12-24")
    private val week = (0L..6L).map { BackupPlan.dayName(today.minusDays(it)) }

    @Test fun `a week of days and half a year of months stay`() {
        val months = (0L..7L).map { BackupPlan.monthName(today.minusMonths(it)) }
        val all = week + BackupPlan.dayName(today.minusDays(7)) + months + "mine.ldbak"
        assertEquals(setOf(BackupPlan.dayName(today.minusDays(7)), months[6], months[7]), BackupPlan.expired(all).toSet())
    }

    @Test fun `today's copy being listed twice doesn't cost an older one`() {
        assertEquals(emptyList(), BackupPlan.expired(week + week.first()))
    }
}
