package app.lifedata.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

class DayFeedTest {
    private val days = LocalDays(ZoneOffset.UTC)
    private val date = LocalDate.of(2026, 12, 22)
    private fun t(h: Int, m: Int = 0) = days.startOf(date) + h * 3_600_000L + m * 60_000L
    private fun build(parts: Set<DayFeed.Part>, name: String = "Gym") = DayFeed.build(
        date, days, mapOf("Exercise" to 50 * 60_000L, "Home" to 780 * 60_000L, "Work" to 10_000L),
        listOf(DayFeed.Visit(Span(t(20), t(31)), "Home", "Home"), DayFeed.Visit(Span(t(6, 21), t(7, 11)), name, "Exercise"), DayFeed.Visit(Span(t(12), t(13)), null, "Social"), DayFeed.Visit(Span(t(-5), t(6, 2)), "Home", "Home")),
        listOf(DayFeed.Trip(Span(t(6, 2), t(6, 21)), TravelMode.CYCLING, 6_240.0)), parts,
    )

    @Test fun `a day is cut at midnight, in order, without private places`() = assertEquals(
        """{"date":"2026-12-22","minutes":{"Home":780,"Exercise":50},"visits":[{"place":"Home","group":"Home","from":"00:00","to":"06:02"},{"place":"Gym","group":"Exercise","from":"06:21","to":"07:11"},{"place":"Home","group":"Home","from":"20:00","to":"24:00"}],"trips":[{"mode":"cycling","from":"06:02","to":"06:21","km":6.2}]}""",
        build(DayFeed.Part.entries.toSet()).toString(),
    )

    @Test fun `only what was asked for goes in`() = assertEquals(setOf("date", "trips"), build(setOf(DayFeed.Part.TRIPS)).keys)

    @Test fun `the laid out file reads back as the same thing, whatever a place is called`() {
        val o = build(DayFeed.Part.entries.toSet(), "The \"Gym\"\n\\ 2")
        assertEquals(o, Json.parseToJsonElement(DayFeed.text(o)).jsonObject)
    }
}
