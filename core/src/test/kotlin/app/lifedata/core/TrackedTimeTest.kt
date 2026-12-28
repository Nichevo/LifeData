package app.lifedata.core

import kotlin.test.Test
import kotlin.test.assertEquals

class TrackedTimeTest {
    private val h = 3_600_000L
    private val tree = CategoryTree(CategoryTree.DEFAULTS)
    private val time = TrackedTime(
        listOf(
            Tracked("1", 8 * h, 10 * h, "Meeting", tags = listOf("Team", "Team")), Tracked("2", 10 * h, 11 * h, "Break", work = false),
            Tracked("3", 11 * h, 15 * h, "Planning", tags = listOf("Team", "Budget")), Tracked("4", 15 * h, 16 * h, "Meeting"),
        ),
        listOf(TimeEntry(0, 12 * h, CategoryTree.WORK_ID, 1), TimeEntry(12 * h, 13 * h, CategoryTree.TRAVEL_ID, null), TimeEntry(13 * h, 24 * h, CategoryTree.HOME_ID, 2)), tree,
    )

    @Test fun `meetings against the rest, and where they were`() {
        assertEquals(
            listOf(ActivityTotal("Planning", true, null, 4 * h, 1, h, 2 * h), ActivityTotal("Meeting", true, null, 3 * h, 2, 2 * h, h), ActivityTotal("Break", false, null, h, 1, h, 0)),
            time.totals(0, 24 * h),
        )
    }

    @Test fun `only the part inside the period counts`() {
        assertEquals(listOf("Meeting" to h, "Break" to h), time.totals(9 * h, 11 * h).map { it.activity to it.ms })
        assertEquals(emptyList(), time.totals(20 * h, 24 * h))
    }

    @Test fun `time with two tags counts under both, and with one twice only once`() {
        assertEquals(listOf("Team" to 6 * h, "Budget" to 4 * h), time.tags(0, 24 * h))
        assertEquals(listOf(8 * h, 15 * h), time.history("Meeting").map { it.startMs })
    }
}
