package app.lifedata.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EarlyTest {
    private val days = LocalDays(ZoneOffset.UTC)
    private val d = LocalDate.of(2026, 12, 22)
    private fun t(h: Int, date: LocalDate = d) = days.startOf(date) + h * 3_600_000L
    private fun entry(id: String, from: String, to: String, name: String) =
        """{"id":"$id","activity":{"id":"9","name":"$name","color":"","folderId":"1"},"duration":{"startedAt":"$from","stoppedAt":"$to"},"note":{"text":null,"tags":[],"mentions":[]}}"""

    @Test fun `reads entries, whichever way the time is written`() {
        val body = """{"timeEntries":[${entry("2", "2026-12-22T10:00:00.000", "2026-12-22T11:00:00.000", "Lunch break")},${entry("1", "2026-12-22T08:00:00.000+0000", "2026-12-22T23:00:00+13:00", "Planning")},{"id":"3","activity":{"name":"Running"},"duration":{"startedAt":"2026-12-22T12:00:00.000"}},${entry("4", "nonsense", "2026-12-22T12:00:00.000", "X")}]}"""
        assertEquals(listOf(Tracked("1", t(8), t(10), "Planning"), Tracked("2", t(10), t(11), "Lunch break", work = false)), Early.entries(body))
    }

    @Test fun `keeps what an entry was about`() {
        val body = """{"timeEntries":[{"id":"1","activity":{"name":"Meeting","color":"#a1B2c3"},"duration":{"startedAt":"2026-12-22T08:00:00.000","stoppedAt":"2026-12-22T09:00:00.000"},"note":{"text":"Budget <{{|t|1|}}> with <{{|m|2|}}>","tags":[{"id":1,"label":"Finance"},{"id":2}],"mentions":[]}},{"id":"2","activity":{"name":"Planning","color":"red"},"duration":{"startedAt":"2026-12-22T09:00:00.000","stoppedAt":"2026-12-22T10:00:00.000"},"note":{"text":"<{{|t|1|}}>","tags":null}}]}"""
        assertEquals(listOf(Tracked("1", t(8), t(9), "Meeting", tags = listOf("Finance"), note = "Budget with", colorArgb = 0xFFA1B2C3), Tracked("2", t(9), t(10), "Planning")), Early.entries(body))
    }

    @Test fun `asks in UTC, and signs in`() {
        assertEquals("/time-entries/2026-12-22T00:00:00.000/2026-12-23T00:00:00.001", Early.entriesPath(t(0), t(24) + 1))
        assertEquals("""{"apiKey":"a\"b","apiSecret":"c"}""", Early.signIn("a\"b", "c"))
        assertEquals("xyz", Early.token("""{"token":"xyz"}"""))
        assertTrue(Early.isBreak("Break") && !Early.isBreak("Breakage reports"))
        assertEquals(t(0), Instant.parse(Early.time(t(0)) + "Z").toEpochMilli())
    }

    @Test fun `what you say about a day wins over the tracker`() {
        val tracked = listOf(Tracked("1", t(8), t(12), "Planning"), Tracked("2", t(12), t(13), "Break", work = false), Tracked("3", t(13), t(17), "Planning"))
        assertEquals(listOf(Span(t(8), t(12)), Span(t(13), t(17))), Worked(emptyList(), tracked = tracked).spans(days))
        assertEquals(listOf(Span(t(9), t(10))), Worked(listOf(HomeWorkDay(d, 540, 600)), tracked = tracked).spans(days))
        assertEquals(emptyList(), Worked(emptyList(), setOf(d), tracked).spans(days))
        assertEquals(listOf(Span(t(9), t(12)), Span(t(13), t(17))), Worked(emptyList(), tracked = tracked).spans(days, listOf(Asleep(t(2), t(9), t(9)))))
        assertEquals(setOf(d), Worked(emptyList(), tracked = tracked).known(days))
    }
}
