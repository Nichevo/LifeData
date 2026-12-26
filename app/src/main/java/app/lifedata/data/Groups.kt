package app.lifedata.data

import app.lifedata.core.CategoryNode
import app.lifedata.core.CategoryTree
import app.lifedata.core.ChangeWhat

/** Changing the groups that places are filed in. */
object Groups {
    /** LifeData itself looks for these: where you sleep and work, every trip, and anything not filed yet. */
    val NEEDED = setOf(CategoryTree.HOME_ID, CategoryTree.WORK_ID, CategoryTree.TRAVEL_ID, CategoryTree.OTHER_ID)

    /** Where [id] could be moved to: any group that isn't itself or inside it. */
    fun parentsFor(tree: CategoryTree, id: Long): List<CategoryNode> = tree.byId.values.filter { !tree.isWithin(it.id, id) }
}

/** With no [parentId] it's a group of its own on Today and Trends. Returns its id. */
suspend fun Repository.addGroup(name: String, parentId: Long?, colorArgb: Long): Long = edit {
    db.categories().insert(CategoryEntity(name = name.trim(), parentId = parentId, colorArgb = colorArgb))
}

suspend fun Repository.renameGroup(id: Long, name: String) = noted(ChangeWhat.GROUP) { noting ->
    noting.about = id
    val c = db.categories().byIdNow(id) ?: return@noted
    // Places are filed by these names, so remember the one it began with.
    if (name.isNotBlank()) db.categories().update(c.copy(name = name.trim(), autoName = c.autoName ?: c.name))
}

/** Groups inside it that had the same colour change with it. */
suspend fun Repository.recolourGroup(id: Long, colorArgb: Long) = noted(ChangeWhat.GROUP) { noting ->
    noting.about = id
    val all = db.categories().allNow()
    val c = all.firstOrNull { it.id == id } ?: return@noted
    val tree = CategoryTree(all.map { CategoryNode(it.id, it.name, it.parentId, it.colorArgb) })
    all.filter { it.colorArgb == c.colorArgb && tree.isWithin(it.id, id) }.forEach { db.categories().update(it.copy(colorArgb = colorArgb)) }
}

/** Puts a group inside another, or on its own with null. Does nothing if that would put it inside itself. */
suspend fun Repository.moveGroup(id: Long, parentId: Long?) = noted(ChangeWhat.GROUP) { noting ->
    noting.about = id
    val all = db.categories().allNow()
    val c = all.firstOrNull { it.id == id && id !in Groups.NEEDED } ?: return@noted
    val tree = CategoryTree(all.map { CategoryNode(it.id, it.name, it.parentId, it.colorArgb) })
    if (parentId == null || Groups.parentsFor(tree, id).any { it.id == parentId }) db.categories().update(c.copy(parentId = parentId, autoName = c.autoName ?: c.name))
}

/**
 * Its places, and visits you'd filed in it by hand, move up to the group it was in, or to Other if
 * it stood alone. So do the groups inside it. A goal for its time or visits goes, because the group
 * above would count for more than you meant.
 */
suspend fun Repository.deleteGroup(id: Long) = noted(ChangeWhat.DELETED_GROUP) { noting ->
    noting.about = id
    if (id in Groups.NEEDED) return@noted
    val c = db.categories().byIdNow(id) ?: return@noted
    val up = c.parentId?.let { db.categories().byIdNow(it)?.id }
    db.places().moveCategory(id, up ?: CategoryTree.OTHER_ID)
    db.visits().moveCategory(id, up ?: CategoryTree.OTHER_ID)
    db.categories().allNow().filter { it.parentId == id }.forEach { db.categories().update(it.copy(parentId = up)) }
    db.goals().allNow().filter { it.categoryId == id }.forEach { db.goals().delete(it.id) }
    db.categories().update(c.copy(gone = true))
}

/** Files several places at once. Past visits count there too, except ones you filed by hand. */
suspend fun Repository.setPlacesCategory(ids: Collection<Long>, categoryId: Long) = noted(ChangeWhat.PLACE_GROUP) {
    ids.mapNotNull { db.places().byIdNow(it) }.forEach { db.places().update(it.copy(categoryId = categoryId, categoryUserSet = true)) }
}
