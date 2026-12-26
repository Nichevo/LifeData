package app.lifedata.ui.screens

import app.lifedata.ui.Danger
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.CategoryNode
import app.lifedata.core.CategoryTree
import app.lifedata.core.TimeEntry
import app.lifedata.data.Groups
import app.lifedata.data.PlaceEntity
import app.lifedata.data.addGroup
import app.lifedata.data.deleteGroup
import app.lifedata.data.moveGroup
import app.lifedata.data.recolourGroup
import app.lifedata.data.renameGroup
import app.lifedata.data.setPlacesCategory
import app.lifedata.ui.Card
import app.lifedata.ui.CategoryPickerDialog
import app.lifedata.ui.Dot
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.Line
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import app.lifedata.ui.SectionLabel
import app.lifedata.ui.TotalRow
import java.time.LocalDate

private val COLOURS = listOf(
    0xFFC2417A to "Pink", 0xFFE08BB2 to "Light pink", 0xFFB3261E to "Red", 0xFFE07A2E to "Orange", 0xFFB07A10 to "Mustard", 0xFF2E9E5B to "Green",
    0xFF1F9A8A to "Teal", 0xFF2A8BB5 to "Sea blue", 0xFF7CBBD3 to "Light blue", 0xFF3B6FD8 to "Blue", 0xFF7B5CD6 to "Purple", 0xFF9AA0A6 to "Grey",
)

/** A place you've been, with your time there. */
private class Been(val place: PlaceEntity, val visits: Int, val ms: Long)

/** Every place with a visit, the most time first. */
private fun been(places: List<PlaceEntity>, entries: List<TimeEntry>): List<Been> {
    val visits = entries.filter { it.placeId != null }.groupBy { it.placeId!! }
    return places.mapNotNull { p -> visits[p.id]?.let { v -> Been(p, v.size, v.sumOf { it.endMs - it.startMs }) } }.sortedByDescending { it.ms }
}

private fun count(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

private fun PlaceEntity.group() = categoryId ?: CategoryTree.OTHER_ID

/** Every group and what's in it, with places that have none at the top. */
@Composable
fun GroupsScreen(vm: MainViewModel, onGroup: (Long) -> Unit, onBack: () -> Unit) {
    val tree by vm.tree.collectAsState()
    val places by vm.places.collectAsState()
    val entries by vm.entries.collectAsState()
    val been = remember(places, entries) { been(places, entries) }
    var adding by remember { mutableStateOf(false) }
    val rows = remember(tree) {
        buildList {
            fun walk(n: CategoryNode, depth: Int) { add(n to depth); tree.childrenOf(n.id).sortedBy { it.name.lowercase() }.forEach { walk(it, depth + 1) } }
            tree.roots().forEach { walk(it, 0) }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
        Text("Your groups", Modifier.padding(bottom = 12.dp), color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        val loose = been.count { it.place.group() == CategoryTree.OTHER_ID && !it.place.categoryUserSet }
        if (loose > 0) Card(Modifier.padding(bottom = 4.dp)) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                Text(if (loose == 1) "1 place has no group" else "$loose places have no group", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text("Their time counts as ${tree.byId[CategoryTree.OTHER_ID]?.name ?: "Other"} until you put them somewhere.", color = Quiet, fontSize = 13.sp)
                Button(onClick = { onGroup(CategoryTree.OTHER_ID) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Sort them now") }
            }
        }
        SectionLabel("Tap a group to change it")
        Card {
            rows.forEachIndexed { i, (n, depth) ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                val here = been.count { it.place.group() == n.id }
                Row(Modifier.fillMaxWidth().clickable { onGroup(n.id) }.heightIn(min = 52.dp).padding(start = (14 + depth * 22).dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Dot(Fmt.color(n.colorArgb))
                    Column(Modifier.weight(1f)) {
                        Text(n.name, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(if (n.id == CategoryTree.TRAVEL_ID) "Every trip" + (if (here > 0) ", and " + count(here, "place") else "") else count(here, "place"), color = Quiet, fontSize = 12.5.sp)
                    }
                    Text("›", color = Quiet, fontSize = 16.sp)
                }
            }
        }
        OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) { Text("+ New group") }
        Text("${Groups.NEEDED.mapNotNull { tree.byId[it]?.name }.let { it.dropLast(1).joinToString(", ") + " and " + it.last() }} can be renamed and recoloured. They can't be moved or deleted, because LifeData needs them.",
            Modifier.padding(top = 6.dp), color = Quiet, fontSize = 12.sp)
        Spacer(Modifier.height(24.dp))
    }
    if (adding) NewGroupDialog(vm, tree, null, onAdded = onGroup) { adding = false }
}

/** Name, and what it sits under. A colour is picked for you, and can be changed on its page. */
@Composable
private fun NewGroupDialog(vm: MainViewModel, tree: CategoryTree, under: Long?, onAdded: (Long) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var parent by rememberSaveable { mutableStateOf(under) }
    var picking by remember { mutableStateOf(false) }
    // Changing screens has to happen on the main thread, once it's been saved.
    var added by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(added) { added?.let { onDismiss(); onAdded(it) } }
    if (picking) { ParentPicker(tree.byId.values.toList(), tree, onPick = { parent = it; picking = false }) { picking = false }; return }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New group") },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text("Name, such as Friends") }, singleLine = true)
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(parent?.let { "Under ${tree.byId[it]?.name}" } ?: "A group of its own", Modifier.weight(1f), color = Ink, fontSize = 14.sp)
                    TextButton(onClick = { picking = true }) { Text("Change") }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                val used = tree.roots().map { it.colorArgb }
                val colour = parent?.let { tree.byId[it]?.colorArgb } ?: COLOURS.map { it.first }.firstOrNull { it !in used } ?: COLOURS[1].first
                vm.io { added = vm.repo.addGroup(name, parent, colour) }
            }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Any of [choices], or on its own. */
@Composable
private fun ParentPicker(choices: List<CategoryNode>, tree: CategoryTree, onPick: (Long?) -> Unit, onDismiss: () -> Unit) {
    val rows = choices.map { n -> n to tree.path(n.id).joinToString(" › ") { it.name } }.sortedBy { it.second.lowercase() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Put it under") },
        text = {
            LazyColumn {
                item { Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onPick(null) }, verticalAlignment = Alignment.CenterVertically) { Text("Nothing: a group of its own", fontSize = 15.sp) } }
                items(rows) { (n, path) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onPick(n.id) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Dot(Fmt.color(n.colorArgb), 10.dp); Text(path, fontSize = 15.sp)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** One group: its name, colour, what it sits under, and the places in it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GroupScreen(vm: MainViewModel, id: Long, onGroup: (Long) -> Unit, onPlace: (Long) -> Unit, onAddPlaces: () -> Unit, onBack: () -> Unit) {
    val tree by vm.tree.collectAsState()
    val places by vm.places.collectAsState()
    val entries by vm.entries.collectAsState()
    val days by vm.days.collectAsState()
    val been = remember(places, entries) { been(places, entries) }
    val node = tree.byId[id]
    if (node == null) { if (tree.byId.isNotEmpty()) LaunchedEffect(Unit) { onBack() }; return }
    val needed = id in Groups.NEEDED
    val mine = been.filter { it.place.group() == id }
    val inside = tree.childrenOf(id).sortedBy { it.name.lowercase() }
    var name by rememberSaveable(node.name) { mutableStateOf(node.name) }
    var movingGroup by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf<PlaceEntity?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var all by rememberSaveable { mutableStateOf(false) }

    val today = LocalDate.now(vm.zone); val yearStart = days.startOf(today.withDayOfYear(1))
    val counted by vm.counted.collectAsState()
    val thisYear = counted.entries.filter { it.endMs > yearStart && counted.tree.isWithin(it.categoryId, id) }.sumOf { it.endMs - maxOf(it.startMs, yearStart) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
        Text(node.name, color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(tree.path(id).joinToString(" › ") { it.name } + ". ${count(mine.size, "place")}, ${Fmt.duration(thisYear)} this year.", Modifier.padding(bottom = 8.dp), color = Quiet, fontSize = 13.sp)
        @Composable
        fun About() {
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), trailingIcon = {
                if (name.isNotBlank() && name.trim() != node.name) TextButton(onClick = { vm.io { vm.repo.renameGroup(id, name) } }) { Text("Save") }
            })
            SectionLabel("Colour")
            Card {
                FlowRow(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    COLOURS.forEach { (argb, called) ->
                        val on = argb == node.colorArgb
                        Box(Modifier.size(48.dp).selectable(on, role = Role.RadioButton) { vm.io { vm.repo.recolourGroup(id, argb) } }.semantics { contentDescription = called }, contentAlignment = Alignment.Center) {
                            Box(Modifier.size(40.dp).let { if (on) it.border(2.5.dp, Ink, CircleShape) else it }, contentAlignment = Alignment.Center) { Box(Modifier.size(32.dp).background(Fmt.color(argb), CircleShape)) }
                        }
                    }
                }
            }
            if (!needed) {
                SectionLabel("Sits under")
                Card {
                    val parent = node.parentId?.let { tree.byId[it] }
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        parent?.let { Dot(Fmt.color(it.colorArgb)) }
                        Column(Modifier.weight(1f)) {
                            Text(parent?.name ?: "Nothing", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(if (parent == null) "It has its own line on Today, Trends and the weekly summary" else "Its time counts towards ${tree.rootOf(id)?.name} in your weekly totals", color = Quiet, fontSize = 12.5.sp)
                        }
                        TextButton(onClick = { movingGroup = true }) { Text("Move") }
                    }
                }
            }
            SectionLabel("Groups inside it")
            Card {
                inside.forEach { TotalRow(Fmt.color(it.colorArgb), it.name, "›", onClick = { onGroup(it.id) }) }
                TextButton(onClick = { adding = true }, modifier = Modifier.padding(horizontal = 4.dp)) { Text("+ New group in ${node.name}") }
            }
        }
        @Composable
        fun Places() {
            SectionLabel("Places in this group")
            if (id == CategoryTree.OTHER_ID && mine.isNotEmpty()) Text("Tap Move to file one somewhere else. All its visits go with it.", Modifier.padding(bottom = 6.dp), color = Quiet, fontSize = 12.5.sp)
            Card {
                if (mine.isEmpty()) Text("None yet.", Modifier.padding(14.dp), color = Quiet, fontSize = 14.sp)
                (if (all) mine else mine.take(FIRST)).forEach { b ->
                    Row(Modifier.fillMaxWidth().clickable { onPlace(b.place.id) }.heightIn(min = 56.dp).padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(b.place.name, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(count(b.visits, "visit"), color = Quiet, fontSize = 12.5.sp)
                        }
                        Text(Fmt.duration(b.ms), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = { moving = b.place }) { Text("Move") }
                    }
                }
                if (!all && mine.size > FIRST) TextButton(onClick = { all = true }, modifier = Modifier.padding(horizontal = 4.dp)) { Text("${mine.size - FIRST} more") }
            }
        }
        // Sorting out what has no group is what you came to this one for.
        if (id == CategoryTree.OTHER_ID) { Places(); About() } else { About(); Places() }
        if (id != CategoryTree.OTHER_ID) {
            Button(onClick = onAddPlaces, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) { Text("+ Add places to ${node.name}") }
            Text("Pick from everywhere you've been. Past and future visits both count.", Modifier.padding(top = 4.dp), color = Quiet, fontSize = 12.sp)
        }
        if (!needed) TextButton(onClick = { deleting = true }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) { Text("Delete this group…", color = Danger) }
        Spacer(Modifier.height(24.dp))
    }

    if (adding) NewGroupDialog(vm, tree, id, onAdded = onGroup) { adding = false }
    if (movingGroup) ParentPicker(Groups.parentsFor(tree, id), tree, onPick = { p -> vm.io { vm.repo.moveGroup(id, p) }; movingGroup = false }) { movingGroup = false }
    moving?.let { p ->
        CategoryPickerDialog(tree, "Move ${p.name} to", onPick = { vm.io { vm.repo.setPlaceCategory(p, it.id) }; moving = null }, onDismiss = { moving = null })
    }
    if (deleting) {
        val goals by vm.goals.collectAsState()
        val up = node.parentId?.let { tree.byId[it]?.name }
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete ${node.name}?") },
            text = {
                Text(listOfNotNull(
                    if (mine.isEmpty()) "No places are in it." else "${if (mine.size == 1) "Its place moves" else "Its ${mine.size} places move"} to ${up ?: tree.byId[CategoryTree.OTHER_ID]?.name}, with every visit.",
                    inside.takeIf { it.isNotEmpty() }?.let { "${if (it.size == 1) "The group" else "The ${it.size} groups"} inside it ${if (up == null) "will stand alone" else "move up too"}." },
                    "A weekly goal for it goes as well.".takeIf { goals.any { it.categoryId == id } },
                ).joinToString(" "))
            },
            confirmButton = { TextButton(onClick = { vm.io { vm.repo.deleteGroup(id) }; deleting = false }) { Text("Delete", color = Danger) } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}

private const val FIRST = 12

/** Tick any number of places you've been to put them all in one group. */
@Composable
fun AddPlacesScreen(vm: MainViewModel, id: Long, onDone: () -> Unit) {
    val tree by vm.tree.collectAsState()
    val places by vm.places.collectAsState()
    val entries by vm.entries.collectAsState()
    val been = remember(places, entries) { been(places, entries) }
    var query by rememberSaveable { mutableStateOf("") }
    val picked = remember { mutableStateListOf<Long>() }
    val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
    val shown = been.filter { b -> b.place.group() != id && "${b.place.name} ${b.place.city.orEmpty()} ${tree.path(b.place.group()).joinToString(" ") { it.name }}".lowercase().let { t -> words.all { it in t } } }
        // Ones with no group are the likeliest.
        .sortedBy { it.place.group() != CategoryTree.OTHER_ID }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        TextButton(onClick = onDone, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
        Text("Add places to ${tree.byId[id]?.name ?: "this group"}", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("Search by name, town or group") }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        Card(Modifier.weight(1f)) {
            LazyColumn {
                if (shown.isEmpty()) item { Text(if (words.isEmpty()) "Everywhere you've been is already in it." else "Nothing matches \"$query\".", Modifier.padding(14.dp), color = Quiet, fontSize = 14.sp) }
                items(shown, key = { it.place.id }) { b ->
                    fun toggle() { if (!picked.remove(b.place.id)) picked.add(b.place.id) }
                    Row(Modifier.fillMaxWidth().clickable(onClick = ::toggle).heightIn(min = 56.dp).padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(b.place.id in picked, { toggle() })
                        Column(Modifier.weight(1f)) {
                            Text(b.place.name, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("In ${tree.path(b.place.group()).joinToString(" › ") { it.name }}, ${count(b.visits, "visit")}", color = Quiet, fontSize = 12.5.sp)
                        }
                        Text(Fmt.duration(b.ms), color = Ink, fontSize = 14.sp)
                    }
                }
            }
        }
        Button(onClick = { val ids = picked.toList(); vm.io { vm.repo.setPlacesCategory(ids, id) }; onDone() }, enabled = picked.isNotEmpty(), modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            Text(if (picked.isEmpty()) "Tick the places to add" else "Add " + count(picked.size, "place"))
        }
    }
}
