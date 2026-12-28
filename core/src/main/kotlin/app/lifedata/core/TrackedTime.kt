package app.lifedata.core

/** Time on one activity. [workplaceMs] and [homeMs] are the parts of [ms] you were known to be at each. */
data class ActivityTotal(val activity: String, val work: Boolean, val colorArgb: Long?, val ms: Long, val count: Int, val workplaceMs: Long, val homeMs: Long)

/** What you worked on, as your time tracker has it. [entries] are where you were, and tell work at the workplace from work at home. */
class TrackedTime(tracked: List<Tracked>, entries: List<TimeEntry>, tree: CategoryTree) {
    private val tracked = tracked.sortedBy { it.startMs }
    private val workplace = places(entries, tree, CategoryTree.WORK_ID)
    private val home = places(entries, tree, CategoryTree.HOME_ID)

    fun within(from: Long, to: Long): List<Tracked> = tracked.filter { it.endMs > from && it.startMs < to }

    /** The most time first, with what isn't work after what is. */
    fun totals(from: Long, to: Long): List<ActivityTotal> = within(from, to).groupBy { it.activity }.map { (name, list) ->
        val spans = list.map { clip(it, from, to) }
        ActivityTotal(name, list.last().work, list.last().colorArgb, spans.sumOf { it.ms }, list.size, spans.sumOf(::atWorkplaceMs), spans.sumOf(::atHomeMs))
    }.sortedWith(compareByDescending<ActivityTotal> { it.work }.thenByDescending { it.ms })

    /** Time under each tag, the most first. Time with two tags counts under both. */
    fun tags(from: Long, to: Long): List<Pair<String, Long>> =
        within(from, to).flatMap { t -> t.tags.distinct().map { it to clip(t, from, to).ms } }.groupBy({ it.first }, { it.second }).map { (tag, ms) -> tag to ms.sum() }.sortedByDescending { it.second }

    fun atWorkplaceMs(s: Span): Long = Spans.within(workplace, s).sumOf { it.ms }
    fun atHomeMs(s: Span): Long = Spans.within(home, s).sumOf { it.ms }

    /** One activity's entries in a form a history chart takes. */
    fun history(activity: String): List<TimeEntry> = tracked.filter { it.activity == activity }.map { TimeEntry(it.startMs, it.endMs, CategoryTree.WORK_ID, null) }

    private fun clip(t: Tracked, from: Long, to: Long) = Span(maxOf(t.startMs, from), minOf(t.endMs, to))
    private fun places(entries: List<TimeEntry>, tree: CategoryTree, group: Long) =
        Spans.union(entries.filter { it.placeId != null && tree.isWithin(it.categoryId, group) }.map { Span(it.startMs, it.endMs) })
}
