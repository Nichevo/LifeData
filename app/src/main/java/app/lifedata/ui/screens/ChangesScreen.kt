package app.lifedata.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.ChangeKind
import app.lifedata.core.ChangeWords
import app.lifedata.data.Noted
import app.lifedata.data.changesFlow
import app.lifedata.data.forgetChanges
import app.lifedata.data.noted
import app.lifedata.data.undoChange
import app.lifedata.ui.Card
import app.lifedata.ui.Danger
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.Line
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import app.lifedata.ui.ScreenTitle
import app.lifedata.ui.SectionLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMMM")
private val labelFmt = DateTimeFormatter.ofPattern("EEEE d MMMM")

/** The last 30 days of corrections, merges and deletions, each of which can be undone. */
@Composable
fun ChangesScreen(vm: MainViewModel, onBack: () -> Unit) {
    val changes by remember { vm.repo.changesFlow().map(::noted).flowOn(Dispatchers.Default) }.collectAsState(initial = null)
    val places by vm.places.collectAsState()
    val tree by vm.tree.collectAsState()
    val days by vm.days.collectAsState()
    val entries by vm.repo.timeEntries.collectAsState(initial = emptyList())
    val visitsAt = remember(entries) { entries.groupingBy { it.placeId }.eachCount() }
    var kind by rememberSaveable { mutableStateOf<ChangeKind?>(null) }
    var undoing by remember { mutableStateOf<Noted?>(null) }
    var clearing by remember { mutableStateOf(false) }

    fun words(n: Noted) = ChangeWords(
        n.set, n.what, { id -> places.firstOrNull { it.id == id }?.name }, { tree.byId[it]?.name }, { visitsAt[it] ?: 0 },
        day = { days.at(it).format(dayFmt) },
        times = { s -> if (days.date(s.startMs) == days.date(s.endMs - 1)) Fmt.clocks(s.startMs, s.endMs, days.zoneAt(s.startMs).id, vm.zone) else "${Fmt.clock(s.startMs, days.zoneAt(s.startMs))} to ${Fmt.clock(s.endMs, days.zoneAt(s.endMs))} on ${days.at(s.endMs).format(dayFmt)}" },
        clock = { Fmt.clock(it, days.zoneAt(it)) }, length = Fmt::duration, distance = Fmt::distance, mode = { modeName(modeOf(it)) },
        tagNow = { id -> vm.tags.value.firstOrNull { it.id == id }?.name },
    )

    val today = LocalDate.now(vm.zone)
    val list = changes?.filter { kind == null || it.what.kind == kind }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        item {
            TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
            ScreenTitle("Recently changed")
            Text("The last 30 days.", color = Quiet, fontSize = 13.sp)
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf(null) + ChangeKind.entries).forEach { k -> FilterChip(kind == k, { kind = k }, { Text(k?.name?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "All") }) }
            }
            if (list == null) Text("Working it out…", Modifier.padding(vertical = 20.dp), color = Quiet)
            else if (list.isEmpty()) Card { Text(if (changes.isNullOrEmpty()) "Nothing yet. When you correct, merge or delete something, it's listed here so you can undo it." else "None of these in the last 30 days.", Modifier.padding(14.dp), color = Quiet, fontSize = 14.sp) }
        }
        val byDay = list.orEmpty().groupBy { java.time.Instant.ofEpochMilli(it.atMs).atZone(vm.zone).toLocalDate() }
        items(byDay.entries.toList(), key = { it.key.toEpochDay() }) { (day, those) ->
            SectionLabel(when (day) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> day.format(labelFmt) })
            Card {
                those.forEachIndexed { i, n ->
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                    val w = words(n)
                    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val done = n.undoneMs != null
                        Column(Modifier.weight(1f)) {
                            Text(w.title, color = if (done) Quiet else Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(w.detail, color = Quiet, fontSize = 12.5.sp)
                            n.under?.let { Text("Undo “${words(it).title}” first", color = Quiet, fontSize = 12.5.sp) }
                        }
                        if (done) Text("Undone", Modifier.padding(horizontal = 12.dp), color = Quiet, fontSize = 13.sp)
                        else TextButton(onClick = { undoing = n }, enabled = n.under == null) { Text("Undo") }
                    }
                }
            }
        }
        item {
            Text("After 30 days a change is final. “Delete all my data” clears this list too.", Modifier.padding(top = 12.dp), color = Quiet, fontSize = 12.sp)
            if (!changes.isNullOrEmpty()) TextButton(onClick = { clearing = true }) { Text("Clear this list now", color = Danger) }
            Box(Modifier.height(24.dp))
        }
    }
    undoing?.let { n ->
        val w = words(n)
        AlertDialog(
            onDismissRequest = { undoing = null }, title = { Text("Undo “${w.title}”?") }, text = { Text(w.undoing) },
            confirmButton = { TextButton(onClick = {
                undoing = null
                vm.io { if (!vm.repo.undoChange(n.id)) vm.problem.value = "That can't be undone any more, because something later depends on it." }
            }) { Text("Put it back") } },
            dismissButton = { TextButton(onClick = { undoing = null }) { Text("Cancel") } },
        )
    }
    if (clearing) AlertDialog(
        onDismissRequest = { clearing = false }, title = { Text("Clear this list?") },
        text = { Text("Everything stays as it is now, but nothing listed here can be undone, and anything you deleted is gone for good.") },
        confirmButton = { TextButton(onClick = { clearing = false; vm.io { vm.repo.forgetChanges() } }) { Text("Clear", color = Danger) } },
        dismissButton = { TextButton(onClick = { clearing = false }) { Text("Cancel") } },
    )
}
