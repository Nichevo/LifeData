package app.lifedata.core

import java.time.LocalDate
import java.time.ZonedDateTime

/** How long recording can be paused for. */
object PauseTimes {
    enum class Choice { HOUR, TONIGHT, TOMORROW }

    private const val EVENING = 18
    private const val MORNING = 6

    /** Each choice with when it ends. "Until tonight" goes once it's nearly evening. */
    fun choices(now: ZonedDateTime): List<Pair<Choice, ZonedDateTime>> = listOfNotNull(
        Choice.HOUR to now.plusHours(1),
        (Choice.TONIGHT to now.toLocalDate().atTime(EVENING, 0).atZone(now.zone)).takeIf { (_, at) -> at >= now.plusHours(1) },
        Choice.TOMORROW to now.toLocalDate().plusDays(1).atTime(MORNING, 0).atZone(now.zone),
    )

    /** The next time the clock says [hour]:[minute]: later today, or tomorrow if that's gone. */
    fun next(now: ZonedDateTime, hour: Int, minute: Int): ZonedDateTime {
        fun on(d: LocalDate) = d.atTime(hour, minute).atZone(now.zone)
        return on(now.toLocalDate()).takeIf { it > now } ?: on(now.toLocalDate().plusDays(1))
    }
}
