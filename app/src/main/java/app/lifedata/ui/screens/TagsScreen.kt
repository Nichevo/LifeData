package app.lifedata.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.CategoryTree
import app.lifedata.core.Period
import app.lifedata.core.TagKind
import app.lifedata.core.TagTotal
import app.lifedata.core.TimeEntry
import app.lifedata.data.TagEntity
import app.lifedata.data.deleteTag
import app.lifedata.data.mergeTags
import app.lifedata.data.renameTag
import app.lifedata.data.tagKind
import app.lifedata.ui.Card
import app.lifedata.ui.Danger
import app.lifedata.ui.Fmt
import app.lifedata.ui.HistoryChart
import app.lifedata.ui.Ink
import app.lifedata.ui.KindPicker
import app.lifedata.ui.Line
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.PeriodPicker
import app.lifedata.ui.PeriodStepper
import app.lifedata.ui.Quiet
import app.lifedata.ui.ScreenTitle
import app.lifedata.ui.SectionLabel
import app.lifedata.ui.Tint
import app.lifedata.ui.TotalRow
import app.lifedata.ui.barsAround
import java.time.LocalDate

private fun count(n: Int, one: String) = if (n == 1) "1 $one" else "%,d ${one}s".format(n)

private fun things(t: TagTotal) = listOfNotNull(count(t.visits, "visit").takeIf { t.visits > 0 }, count(t.trips, "trip").takeIf { t.trips > 0 }).joinToString(", ").ifEmpty { "Nothing in this time" }

/** Time with each person, on each project or anything else you've tagged. */
@Composable
fun TagsScreen(vm: MainViewModel, onPlace: (Long) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val tags by vm.tags.collectAsState()
    val time by vm.tagTime.collectAsState()
    val places by vm.places.collectAsState()
    val tree by vm.tree.collectAsState()
    val rollups by vm.rollups.collectAsState()
    val entries by vm.entries.collectAsState()
    val today = LocalDate.now(vm.zone)
    var period by rememberSaveable { mutableStateOf(Period.MONTH) }
    var at by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    var picked by rememberSaveable { mutableLongStateOf(0L) }
    var editing by remember { mutableStateOf<TagEntity?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val date = LocalDate.ofEpochDay(at)
    val earliest = remember(entries) { entries.minOfOrNull { it.startMs }?.let { rollups.days.date(it) } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
        ScreenTitle("Tags")
        val t = time
        if (tags.isEmpty()) {
            Card { Text("No tags yet. Tap a visit on the Timeline and choose “+ Add a tag”. A tag can be a person, a project, a holiday or anything else, and its time is added up here. You can tag trips, whole days and trips away too.",
                Modifier.padding(14.dp), color = Quiet, fontSize = 14.sp) }
            return@Column
        }
        PeriodPicker(period) { period = it }
        PeriodStepper(rollups, period, date, today, earliest) { at = it.toEpochDay() }
        if (t == null) { Text("Working it out…", Modifier.padding(vertical = 20.dp), color = Quiet); return@Column }

        val now = System.currentTimeMillis()
        val range = rollups.rangeContaining(date, period); val before = rollups.previous(range, period)
        val from = range.startMs(rollups.days); val to = range.endMs(rollups.days)
        // A part-finished month is compared with the same part of the last one, as on Trends.
        val prevFrom = before.startMs(rollups.days)
        val prevTo = if (to <= now) before.endMs(rollups.days) else minOf(prevFrom + (now - from), before.endMs(rollups.days))
        val rows = remember(t, tags, range) { tags.map { Triple(it, t.total(it.id, from, to), t.total(it.id, prevFrom, prevTo).ms) } }
        val tag = tags.firstOrNull { it.id == picked } ?: rows.maxBy { it.second.ms }.first
        TagKind.entries.forEach { kind ->
            val those = rows.filter { it.first.tagKind == kind }.sortedByDescending { it.second.ms }
            if (those.isEmpty()) return@forEach
            SectionLabel(kind.many)
            Card {
                those.forEachIndexed { i, (g, sum, was) ->
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                    TagRow(g, sum, was, g.id == tag.id) { picked = g.id }
                }
            }
        }

        SectionLabel(tag.name)
        val all = remember(t, tag.id) { t.total(tag.id) }
        val mine = remember(t, tag.id) { t.pieces(tag.id).map { TimeEntry(it.span.startMs, it.span.endMs, CategoryTree.OTHER_ID, it.placeId) } }
        Card {
            Column(Modifier.padding(14.dp)) {
                HistoryChart("Time per ${period.name.lowercase()}", rollups.barsAround(mine, date, today, period), date, today, period, rollups, Fmt.color(tag.colorArgb), mine.firstOrNull()?.startMs) { at = it.toEpochDay() }
                Text("${Fmt.duration(all.ms)} in all", Modifier.padding(top = 6.dp), color = Quiet, fontSize = 12.5.sp)
            }
        }
        val sum = rows.first { it.first.id == tag.id }.second
        if (sum.places.isNotEmpty()) {
            Box(Modifier.height(10.dp))
            Card {
                sum.places.take(12).forEachIndexed { i, (id, ms) ->
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                    val p = places.firstOrNull { it.id == id }
                    val group = if (id == null) CategoryTree.TRAVEL_ID else p?.categoryId ?: CategoryTree.OTHER_ID
                    TotalRow(Fmt.color(tree.byId[group]?.colorArgb ?: 0xFF9AA0A6), if (id == null) "Travelling" else p?.name ?: "A place", Fmt.duration(ms), onClick = id?.let { { onPlace(it) } })
                }
                if (sum.places.size > 12) Text("And ${sum.places.size - 12} more", Modifier.padding(14.dp), color = Quiet, fontSize = 13.sp)
            }
        }
        val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            val table = t.csv(tag.name, tag.id, rollups.days) { id -> places.firstOrNull { it.id == id }?.takeUnless { it.isPrivate }?.name }
            vm.io { message = runCatching { context.openToWrite(uri).use { it.write(table.toByteArray()) } }.fold({ "Saved." }, { "Couldn't save it: ${it.message ?: "that file can't be written to"}" }) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { editing = tag }, modifier = Modifier.weight(1f)) { Text("Rename or merge") }
            OutlinedButton(onClick = { csv.launch("${tag.name.replace(Regex("[^\\p{L}\\p{N} -]"), "").trim().ifBlank { "tag" }}.csv") }, modifier = Modifier.weight(1f)) { Text("Export as CSV") }
        }
        message?.let { Text(it, Modifier.padding(top = 6.dp), color = Ink, fontSize = 13.sp) }
        Box(Modifier.height(28.dp))
    }
    editing?.let { tag -> EditTagDialog(vm, tag, tags.filter { it.id != tag.id }) { editing = null } }
}

@Composable
private fun TagRow(tag: TagEntity, sum: TagTotal, wasMs: Long, selected: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().background(if (selected) Tint else androidx.compose.ui.graphics.Color.Transparent).clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    val c = Fmt.color(tag.colorArgb)
    Box(Modifier.size(34.dp).background(c.copy(alpha = 0.2f), CircleShape), contentAlignment = Alignment.Center) { Text(tag.name.take(1).uppercase(), color = c, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
    Column(Modifier.weight(1f)) {
        Text(tag.name, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(things(sum), color = Quiet, fontSize = 12.5.sp)
    }
    Column(horizontalAlignment = Alignment.End) {
        Text(Fmt.duration(sum.ms), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (kotlin.math.abs(sum.ms - wasMs) >= 60_000) Text(Fmt.delta(sum.ms - wasMs), color = deltaColor(sum.ms - wasMs), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun EditTagDialog(vm: MainViewModel, tag: TagEntity, others: List<TagEntity>, onClose: () -> Unit) {
    var name by remember { mutableStateOf(tag.name) }
    var kind by remember { mutableStateOf(tag.tagKind) }
    var merging by remember { mutableStateOf(false) }
    val same = others.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onClose, title = { Text(if (merging) "Merge ${tag.name} into" else "Change ${tag.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (merging) others.forEach { o -> Text(o.name, Modifier.fillMaxWidth().clickable { vm.io { vm.repo.mergeTags(tag.id, o.id) }; onClose() }.padding(vertical = 12.dp), color = Ink, fontSize = 16.sp) }
                else {
                    OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") })
                    if (same != null) Text("There's already a tag called ${same.name}. Saving merges the two.", color = Quiet, fontSize = 12.5.sp)
                    else KindPicker(kind) { kind = it }
                    if (others.isNotEmpty()) TextButton(onClick = { merging = true }) { Text("Merge into another tag…") }
                    TextButton(onClick = { vm.io { vm.repo.deleteTag(tag.id) }; onClose() }) { Text("Delete this tag", color = Danger) }
                    Text("Deleting takes it off everything and leaves the visits and trips as they are. You can undo these under Your data › Recently changed.", color = Quiet, fontSize = 12.sp)
                }
            }
        },
        confirmButton = { if (!merging) TextButton(enabled = name.isNotBlank(), onClick = { vm.io { if (same != null) vm.repo.mergeTags(tag.id, same.id) else vm.repo.renameTag(tag.id, name, kind) }; onClose() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
