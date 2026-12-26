package app.lifedata.data

import app.lifedata.core.Asleep
import app.lifedata.core.CategoryTree
import app.lifedata.core.ChangeWhat
import app.lifedata.core.HomeWork
import app.lifedata.core.HomeWorkDay
import app.lifedata.core.Rollups
import app.lifedata.core.Sleep
import app.lifedata.core.Span
import app.lifedata.core.TimeEntry
import app.lifedata.core.WorkHours
import java.time.LocalDate

/** The days you worked from home, leaving out the ones you said you didn't. */
fun List<HomeWorkEntity>.worked(): List<HomeWorkDay> = filter { it.worked }.map { it.toCore() }

/** Says you worked from home on these days, between the times each one has. */
suspend fun Repository.workedFromHome(list: List<HomeWorkDay>, now: Long = System.currentTimeMillis()) = noted(ChangeWhat.HOME_WORK) { noting ->
    list.forEach { noting.about = say(HomeWorkEntity(day = it.date.toEpochDay(), worked = true, startMin = it.startMin, endMin = it.endMin, atMs = now)) }
}

/** Says you didn't work from home on [date], so it isn't asked about again. */
suspend fun Repository.notFromHome(date: LocalDate, now: Long = System.currentTimeMillis()) = noted(ChangeWhat.HOME_WORK) { noting ->
    noting.about = say(HomeWorkEntity(day = date.toEpochDay(), worked = false, startMin = 0, endMin = 0, atMs = now))
}

/** Gives every day that had the usual hours [was] the hours [now] instead. Days with hours of their own keep them. */
suspend fun Repository.changeUsualHours(was: WorkHours, now: WorkHours) = noted(ChangeWhat.HOME_WORK) {
    db.homeWork().allNow().filter { it.worked && it.startMin == was.startMin && it.endMin == was.endMin }
        .forEach { db.homeWork().update(it.copy(startMin = now.startMin, endMin = now.endMin)) }
}

private suspend fun Repository.say(row: HomeWorkEntity): Long {
    val had = db.homeWork().allNow().filter { it.day == row.day }
    if (had.isEmpty()) return db.homeWork().insert(row)
    had.drop(1).forEach { db.homeWork().delete(it.id) }
    db.homeWork().update(row.copy(id = had[0].id))
    return had[0].id
}

/**
 * Time as Today, Trends and the widgets show it: the hours you worked from home as Work, and sleep
 * apart from Home when that's wanted and known. Its entries come in pieces, so anything that counts
 * visits or asks where you were needs the ones it was made from.
 */
class ShownTime(
    entries: List<TimeEntry>, rollups: Rollups, tree: CategoryTree, /** Sleep to show apart from Home. */ val asleep: List<Asleep>,
    worked: List<HomeWorkDay> = emptyList(), /** All the sleep that's known: none of it is work. */ slept: List<Asleep> = asleep,
) {
    /** When you were working from home, if you were at home. */
    val working: List<Span> = HomeWork.spans(worked, rollups.days, slept)
    val entries: List<TimeEntry> = Sleep.split(HomeWork.split(entries, working, tree), asleep, tree)
    /** Your groups, with the ones that are only for show. */
    val tree: CategoryTree = tree.let { if (worked.isEmpty()) it else HomeWork.tree(it) }.let { if (asleep.isEmpty()) it else Sleep.tree(it) }
    val rollups: Rollups = if (asleep.isEmpty() && worked.isEmpty()) rollups else Rollups(this.tree, rollups.days, asleep = asleep)

    /** Time worked from home in [from] until [to]. */
    fun fromHomeMs(from: Long, to: Long): Long = entries.filter { it.categoryId == HomeWork.ID }.sumOf { (minOf(it.endMs, to) - maxOf(it.startMs, from)).coerceAtLeast(0) }
}
