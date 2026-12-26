package app.lifedata.data

import app.lifedata.core.Asleep
import app.lifedata.core.CategoryTree
import app.lifedata.core.Rollups
import app.lifedata.core.Sleep
import app.lifedata.core.Span
import app.lifedata.core.TimeEntry

/** Shorter than any whole day, longer than any visit you'd delete on its own. */
private const val DELETED_DAY_MS = 20 * 3_600_000L

/**
 * Keeps [nights], what Health Connect has for the nights you woke from in [window], in place of what
 * was kept for them before. Ones that end on a day you deleted stay deleted. True if anything changed.
 */
suspend fun Repository.keepSleep(window: Span, nights: List<Asleep>): Boolean = edit {
    val deleted = db.removed().spansBetween(window.startMs, window.endMs).filter { it.endMs - it.startMs >= DELETED_DAY_MS }
    fun inside(n: Asleep) = n.wokeMs in window.startMs until window.endMs
    val new = nights.filter { n -> inside(n) && deleted.none { n.wokeMs in it.startMs until it.endMs } }.sortedBy { it.startMs }
    if (new == db.sleeps().allNow().map { it.toCore() }.filter(::inside)) return@edit false
    db.sleeps().deleteBetween(window.startMs, window.endMs)
    db.sleeps().insertAll(new.map { SleepEntity(startMs = it.startMs, endMs = it.endMs, wokeMs = it.wokeMs) })
    true
}

/**
 * Time as Today, Trends and the widgets show it, with sleep apart from Home when that's wanted and
 * known. Its entries come in pieces, so anything that counts visits needs the ones it was made from.
 */
class ShownTime(entries: List<TimeEntry>, rollups: Rollups, tree: CategoryTree, val asleep: List<Asleep>) {
    val entries: List<TimeEntry> = Sleep.split(entries, asleep, tree)
    val rollups: Rollups = if (asleep.isEmpty()) rollups else Rollups(Sleep.tree(tree), rollups.days, asleep = asleep)
}
