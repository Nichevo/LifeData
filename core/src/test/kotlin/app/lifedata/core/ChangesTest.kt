package app.lifedata.core

import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChangesTest {
    private fun row(id: Long, start: Long, end: Long, note: String? = null): Fields = mapOf("id" to id, "startMs" to start, "endMs" to end, "note" to note, "km" to 5.0)

    @Test fun `a change survives being saved`() {
        val rows = ChangeSet.rows("visits", listOf(row(1, 0, 10, "a \"b\"\n12"), row(2, 10, 20)), listOf(row(1, 0, 8, "12"), row(3, 20, 30)))
        val back = ChangeSet.decode(ChangeSet(rows, mapOf("visits" to 9L), 1).encode())
        assertEquals(rows, back.rows); assertEquals(mapOf("visits" to 9L), back.tops); assertEquals(1L, back.about)
        assertEquals(mapOf<String, Any?>("endMs" to 8L, "note" to "12"), back.rows.first { it.id == 1L }.after)
        assertTrue(back.rows.first { it.id == 1L }.before!!["km"] is Double)
    }

    @Test fun `the same row under a new id is no change`() {
        assertEquals(emptyList(), ChangeSet.rows("visits", listOf(row(1, 0, 10)), listOf(row(7, 0, 10))))
        assertEquals(listOf(2L), ChangeSet.rows("visits", listOf(row(1, 0, 10), row(2, 0, 10)), listOf(row(7, 0, 10))).map { it.id })
    }

    @Test fun `only a change to the same rows or time is in the way`() {
        fun set(vararg r: RowChange) = ChangeSet(r.toList())
        val deleted = set(RowChange("visits", 1, row(1, 100, 200), null))
        assertTrue(deleted.isUnder(set(RowChange("visits", 5, null, row(5, 150, 300)))))
        assertFalse(deleted.isUnder(set(RowChange("visits", 5, null, row(5, 200, 300)))))
        // A note on another visit at the same time moves nothing.
        assertFalse(deleted.isUnder(set(RowChange("visits", 5, row(5, 150, 300), mapOf("note" to "x")))))
        assertTrue(deleted.isUnder(set(RowChange("visits", 1, row(1, 0, 1), mapOf("note" to "x")))))
    }

    @Test fun `tags are saved as ids`() {
        assertEquals(",3,12,", TagIds.encode(listOf(3, 12, 3))); assertEquals(null, TagIds.encode(emptyList()))
        assertEquals(listOf(3L, 12L), TagIds.decode(",3,12,")); assertEquals(",12,", TagIds.swap(",3,12,", 3, 12)); assertEquals(null, TagIds.swap(",3,", 3, null))
    }

    @Test fun `a tag's time as a table`() {
        val t = TagTime(listOf(TagStay(1, Span(0, 5_400_000), 9, listOf(2)), TagStay(4, Span(5_400_000, 7_200_000), null, emptyList())), listOf(TagStretch(Span(6_300_000, 90_000_000), listOf(2))))
        assertEquals("tag,date,from,to,hours,place\n\"Sam, etc\",1970-01-01,00:00,01:30,1.50,Private place\n\"Sam, etc\",1970-01-01,01:45,02:00,0.25,Travelling\n", t.csv("Sam, etc", 2, LocalDays(ZoneOffset.UTC)) { null })
    }
}
