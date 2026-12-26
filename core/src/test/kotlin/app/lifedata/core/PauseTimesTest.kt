package app.lifedata.core

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class PauseTimesTest {
    private val zone = ZoneId.of("Pacific/Auckland")
    private fun at(h: Int, m: Int = 0, day: Int = 22) = ZonedDateTime.of(2026, 12, day, h, m, 0, 0, zone)

    @Test fun `in the afternoon there are three choices`() = assertEquals(
        listOf(PauseTimes.Choice.HOUR to at(15, 10), PauseTimes.Choice.TONIGHT to at(18), PauseTimes.Choice.TOMORROW to at(6, day = 23)),
        PauseTimes.choices(at(14, 10)),
    )

    @Test fun `until tonight goes once an hour covers it`() =
        assertEquals(listOf(PauseTimes.Choice.HOUR, PauseTimes.Choice.TOMORROW), PauseTimes.choices(at(17, 30)).map { it.first })

    @Test fun `a time already gone today means tomorrow`() {
        assertEquals(at(20, 15), PauseTimes.next(at(14), 20, 15))
        assertEquals(at(9, day = 23), PauseTimes.next(at(14), 9, 0))
        assertEquals(at(14, day = 23), PauseTimes.next(at(14), 14, 0))
    }
}
