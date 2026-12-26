package app.lifedata.core

/**
 * A node in the category tree. Top-level categories (Home, Work, Shopping...) have no parent;
 * groups such as Shopping > Supermarkets have the category as parent and can nest further.
 */
data class CategoryNode(val id: Long, val name: String, val parentId: Long?, val colorArgb: Long)

class CategoryTree(nodes: Collection<CategoryNode>) {
    val byId: Map<Long, CategoryNode> = nodes.associateBy { it.id }
    private val children: Map<Long?, List<CategoryNode>> = nodes.groupBy { it.parentId }

    fun roots(): List<CategoryNode> = children[null].orEmpty()
    fun childrenOf(id: Long): List<CategoryNode> = children[id].orEmpty()

    /** Path from the root down to [id], e.g. [Shopping, Supermarkets]. */
    fun path(id: Long): List<CategoryNode> {
        val out = ArrayDeque<CategoryNode>()
        var cur = byId[id]
        val seen = HashSet<Long>()
        while (cur != null && seen.add(cur.id)) {
            out.addFirst(cur)
            cur = cur.parentId?.let { byId[it] }
        }
        return out.toList()
    }

    fun rootOf(id: Long): CategoryNode? = path(id).firstOrNull()

    /** True if [id] is [ancestorId] or sits anywhere below it. */
    fun isWithin(id: Long, ancestorId: Long): Boolean = path(id).any { it.id == ancestorId }

    companion object {
        /** Starter set created on first run. Colours match the design mockups. */
        val DEFAULTS = listOf(
            CategoryNode(1, "Home", null, 0xFF3B6FD8),
            CategoryNode(2, "Work", null, 0xFFE07A2E),
            CategoryNode(3, "Social", null, 0xFFC2417A),
            CategoryNode(4, "Exercise", null, 0xFF7B5CD6),
            CategoryNode(5, "Shopping", null, 0xFF2A8BB5),
            CategoryNode(6, "Travel", null, 0xFF1F9A8A),
            CategoryNode(7, "Other", null, 0xFF9AA0A6),
            CategoryNode(8, "Supermarkets", 5, 0xFF2A8BB5),
        )
        const val HOME_ID = 1L
        const val WORK_ID = 2L
        const val TRAVEL_ID = 6L
        const val OTHER_ID = 7L
    }
}
