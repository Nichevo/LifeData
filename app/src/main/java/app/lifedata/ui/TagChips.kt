package app.lifedata.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.TagKind
import app.lifedata.data.TagEntity
import app.lifedata.data.addTag
import app.lifedata.data.suggestTags

/** The tags on something, with a cross to take each off and a button to add one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagChips(
    vm: MainViewModel, on: List<Long>, /** Tags used here before are offered straight away. */ placeId: Long? = null, modifier: Modifier = Modifier,
    /** Shown when there are no tags on it yet. */ hint: String? = null, onTag: suspend (Long, Boolean) -> Unit,
) {
    val tags by vm.tags.collectAsState()
    var adding by remember { mutableStateOf(false) }
    Column(modifier) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            on.mapNotNull { id -> tags.firstOrNull { it.id == id } }.forEach { t ->
                val c = Fmt.color(t.colorArgb)
                Text("${t.name}  ×", Modifier.clip(RoundedCornerShape(8.dp)).background(c.copy(alpha = 0.18f)).clickable(onClickLabel = "Take off ${t.name}") { vm.io { onTag(t.id, false) } }.padding(horizontal = 12.dp, vertical = 8.dp),
                    color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Outlined("+ Add a tag") { adding = true }
        }
        if (placeId != null) {
            val tagged by remember { vm.repo.db.visits().tagged() }.collectAsState(initial = emptyList())
            val here = remember(tags, tagged, on) { suggestTags(tags, tagged, placeId, on).first.take(4) }
            if (here.isNotEmpty()) {
                Text("Used here before", Modifier.padding(top = 8.dp, bottom = 4.dp), color = Quiet, fontSize = 12.5.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { here.forEach { t -> Outlined(t.name) { vm.io { onTag(t.id, true) } } } }
            }
        }
        if (hint != null && on.isEmpty()) Text(hint, Modifier.padding(top = 6.dp), color = Quiet, fontSize = 12.sp)
    }
    if (adding) AddTagDialog(vm, tags.filter { it.id !in on }, onPick = { id -> adding = false; vm.io { onTag(id, true) } },
        onNew = { name, kind -> adding = false; vm.io { onTag(vm.repo.addTag(name, kind), true) } }, onDismiss = { adding = false })
}

@Composable
private fun Outlined(text: String, onClick: () -> Unit) =
    Text(text, Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).border(1.dp, Quiet.copy(alpha = 0.5f), RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 8.dp), color = Ink, fontSize = 14.sp)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddTagDialog(vm: MainViewModel, tags: List<TagEntity>, onPick: (Long) -> Unit, onNew: (String, TagKind) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(TagKind.PERSON) }
    val tagged by remember { vm.repo.db.visits().tagged() }.collectAsState(initial = emptyList())
    val same = tags.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Add a tag") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") })
                val near = suggestTags(tags, tagged, null, emptyList()).second.filter { it.name.contains(name.trim(), ignoreCase = true) }.take(8)
                if (near.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { near.forEach { t -> Outlined(t.name) { onPick(t.id) } } }
                if (name.isNotBlank() && same == null) {
                    Text("What is it?", color = Quiet, fontSize = 12.5.sp)
                    KindPicker(kind) { kind = it }
                }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { if (same != null) onPick(same.id) else onNew(name, kind) }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KindPicker(kind: TagKind, onPick: (TagKind) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { TagKind.entries.forEach { k -> FilterChip(kind == k, { onPick(k) }, { Text(k.one) }) } }
