package app.lifedata.core

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

class RollupsTest {
    private val zone = ZoneId.of("Pacific/Auckland")
    private val tree = CategoryTree(CategoryTree.DEFAULTS + CategoryNode(9, "Hardware", 5, 0))
    private val r = Rollups(tree, LocalDays(zone))
    private val hour = 3_600_000L

    private fun at(date: String, h: Int) = LocalDate.parse(date).atStartOfDay(zone).toInstant().toEpochMilli() + h * hour
    private fun e(date: String, from: Int, to: Int, cat: Long, place: Long? = null) = TimeEntry(at(date, from), at(date, to), cat, place)

    @Test
    fun `week totals compare with last week and nest groups under their category`() {
        val entries = listOf(
            e("2026-12-07", 9, 17, 2), // Mon work 8h
            e("2026-12-08", 9, 15, 2), // Tue work 6h
            e("2026-12-12", 10, 11, 8, place = 100), // Sat supermarket 1h
            e("2026-12-12", 11, 13, 9, place = 200), // Sat hardware 2h
            e("2026-11-30", 9, 19, 2), // last week work 10h
        )
        val totals = r.totals(entries, LocalDate.parse("2026-12-12"), Period.WEEK).associateBy { it.category.name }
        assertEquals(14 * hour, totals["Work"]!!.ms)
        assertEquals(10 * hour, totals["Work"]!!.previousMs)
        assertEquals(3 * hour, totals["Shopping"]!!.ms)

        val shopping = r.totals(entries, LocalDate.parse("2026-12-12"), Period.WEEK, parentId = 5).associateBy { it.category.name }
        assertEquals(1 * hour, shopping["Supermarkets"]!!.ms)
        assertEquals(2 * hour, shopping["Hardware"]!!.ms)

        assertEquals(listOf(DrillPlace(100, hour, 1)), r.drill(entries, LocalDate.parse("2026-12-12"), Period.WEEK, 8, Long.MAX_VALUE).places)
    }

    @Test
    fun `a visit across midnight is split between days`() {
        val entry = TimeEntry(at("2026-12-10", 22), at("2026-12-11", 7), 1, null)
        assertEquals(2 * hour, r.totals(listOf(entry), LocalDate.parse("2026-12-10"), Period.DAY).first().ms)
        assertEquals(7 * hour, r.totals(listOf(entry), LocalDate.parse("2026-12-11"), Period.DAY).first().ms)
    }

    @Test
    fun `history returns oldest first`() {
        val entries = listOf(e("2026-10-05", 9, 10, 4), e("2026-12-01", 9, 12, 4))
        val h = r.bars(entries, LocalDate.parse("2026-12-12"), Period.MONTH, count = 3)
        assertEquals(listOf(1 * hour, 0L, 3 * hour), h.map { it.ms })
        assertEquals(LocalDate.parse("2026-10-01"), h.first().range.start)
    }

    @Test
    fun `part-finished week compares against same point last week`() {
        val entries = listOf(e("2026-12-07", 9, 10, 4), e("2026-12-03", 9, 10, 4), e("2026-12-05", 9, 10, 4))
        // "Now" is Monday 8 Dec 9am NZ: last week only counts up to Monday 9am too.
        val now = at("2026-12-08", 9)
        val t = r.totals(entries, LocalDate.parse("2026-12-08"), Period.WEEK, upToMs = now).first { it.category.id == 4L }
        assertEquals(hour, t.ms)
        assertEquals(0L, t.previousMs)
    }

    @Test
    fun `the average leaves out the time before recording began and the period under way`() {
        val entries = listOf(e("2026-12-08", 0, 10, 2), e("2026-12-15", 0, 20, 2), e("2026-12-22", 0, 1, 2))
        val bars = r.bars(entries, LocalDate.parse("2026-12-22"), Period.WEEK, 12)
        fun average(firstMs: Long?, now: Long) = r.average(bars, firstMs, now) { it.ms.toDouble() } / hour
        assertEquals(15.0, average(at("2026-12-07", 0), at("2026-12-22", 1)))
        // Began part way through the first week, so only the second was whole.
        assertEquals(20.0, average(at("2026-12-08", 0), at("2026-12-22", 1)))
        // Nothing finished yet: the week under way is all there is.
        assertEquals(1.0, average(at("2026-12-21", 5), at("2026-12-22", 1)))
        assertEquals(0.0, average(null, at("2026-12-22", 1)))
    }
}
