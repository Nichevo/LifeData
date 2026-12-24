package app.lifedata.core

import java.time.LocalDate
import java.time.YearMonth

/** Which dated backups to keep: one a day for a week and one a month for half a year. */
object BackupPlan {
    const val DAYS = 7
    const val MONTHS = 6
    private val DAY = Regex("""lifedata-(\d{4}-\d{2}-\d{2})\.ldbak""")
    private val MONTH = Regex("""lifedata-(\d{4}-\d{2})\.ldbak""")

    fun dayName(d: LocalDate) = "lifedata-$d.ldbak"
    fun monthName(d: LocalDate) = "lifedata-${YearMonth.from(d)}.ldbak"

    /**
     * The files that can go. The newest [DAYS] and [MONTHS] stay however old they are, so a phone
     * that hasn't synced for a while never loses its last good copies. Anything not named by
     * LifeData is left alone.
     */
    fun expired(names: List<String>): List<String> =
        names.distinct().filter { DAY.matches(it) }.sortedDescending().drop(DAYS) + names.distinct().filter { MONTH.matches(it) }.sortedDescending().drop(MONTHS)
}
