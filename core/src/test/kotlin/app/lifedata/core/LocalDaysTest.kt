package app.lifedata.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

class LocalDaysTest {
    private val nz = ZoneId.of("Pacific/Auckland")
    private fun utc(s: String) = Instant.parse(s).toEpochMilli()
    private fun stay(from: String, to: String, zone: String?) = LocalDays.Stay(utc(from), utc(to), zone)
    private fun d(s: String) = LocalDate.parse(s)

    /** Every day starts where the last one ended, and each moment counts towards the day it falls in. */
    private fun assertWhole(days: LocalDays, from: String, to: String) {
        var day = d(from)
        while (day < d(to)) {
            val start = days.startOf(day); val next = days.startOf(day.plusDays(1))
            check(next >= start) { "$day ends before it starts" }
            if (next > start) { assertEquals(day, days.date(start)); assertEquals(day, days.date(next - 1)) }
            day = day.plusDays(1)
        }
    }

    // Home until 1 June 2026, 14:00 NZ. In London from 2 June 05:30 BST until the 10th. Home again on the 12th.
    private val london = LocalDays.of(listOf(
        stay("2026-05-20T00:00:00Z", "2026-06-01T02:00:00Z", "Pacific/Auckland"),
        stay("2026-06-02T04:30:00Z", "2026-06-10T10:00:00Z", "Europe/London"),
        stay("2026-06-11T18:00:00Z", "2026-06-20T00:00:00Z", "Pacific/Auckland"),
    ), nz)

    @Test fun `a day in London stays a London day once you're home`() {
        assertEquals(utc("2026-06-04T23:00:00Z"), london.startOf(d("2026-06-05")))
        assertEquals(utc("2026-06-05T23:00:00Z"), london.startOf(d("2026-06-06")))
        assertEquals(d("2026-06-05"), london.date(utc("2026-06-05T12:30:00Z"))) // already the 6th in New Zealand
        assertEquals(utc("2026-06-05T11:00:00Z"), london.at(d("2026-06-05"), LocalTime.NOON))
    }

    @Test fun `days at home are as they always were, and none is lost on the way`() {
        val home = LocalDays(nz)
        assertEquals(home.startOf(d("2026-05-25")), london.startOf(d("2026-05-25")))
        assertEquals(home.startOf(d("2026-06-15")), london.startOf(d("2026-06-15")))
        assertWhole(london, "2026-05-20", "2026-06-20")
        assertWhole(home, "2026-01-01", "2026-12-31")
    }

    @Test fun `crossing the date line repeats or skips a date, but never time`() {
        // Auckland to Honolulu lands the evening before; and back, a date is skipped.
        val days = LocalDays.of(listOf(
            stay("2026-06-01T00:00:00Z", "2026-06-05T10:00:00Z", "Pacific/Auckland"),
            stay("2026-06-05T19:00:00Z", "2026-06-10T22:00:00Z", "Pacific/Honolulu"),
            stay("2026-06-11T07:30:00Z", "2026-06-20T00:00:00Z", "Pacific/Auckland"),
        ), nz)
        assertWhole(days, "2026-06-01", "2026-06-20")
    }

    @Test fun `places without a known zone don't change the clocks, and now is the phone's`() {
        assertEquals(LocalDays(nz), LocalDays.of(listOf(stay("2026-06-01T00:00:00Z", "2026-06-02T00:00:00Z", null)), nz))
        assertEquals(LocalDays(nz), LocalDays.of(listOf(stay("2026-06-01T00:00:00Z", "2026-06-02T00:00:00Z", "Nowhere/Else")), nz))
        val away = LocalDays.of(listOf(stay("2026-06-01T00:00:00Z", "2026-06-02T00:00:00Z", "Pacific/Auckland")), ZoneId.of("Asia/Tokyo"))
        assertEquals(nz, away.zoneAt(utc("2026-06-01T12:00:00Z")))
        assertEquals(ZoneId.of("Asia/Tokyo"), away.zoneAt(utc("2026-06-03T00:00:00Z")))
    }
}
