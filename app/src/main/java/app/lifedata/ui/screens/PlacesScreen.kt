package app.lifedata.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.ui.Card
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.Line
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Search every place you've been, with all-time totals, and the notes you've made there. */
@Composable
fun PlacesScreen(vm: MainViewModel, onPlace: (Long) -> Unit, onDay: (LocalDate) -> Unit, onBack: () -> Unit) {
    val places by vm.places.collectAsState()
    val entries by vm.entries.collectAsState()
    val tree by vm.tree.collectAsState()
    var query by rememberSaveable { androidx.compose.runtime.mutableStateOf("") }
    var sort by rememberSaveable { mutableIntStateOf(0) }

    data class Row3(val id: Long, val name: String, val path: String, val where: String, val totalMs: Long, val visits: Int, val lastMs: Long, val color: Long)

    val visitsByPlace = entries.filter { it.placeId != null }.groupBy { it.placeId!! }
    val rows = places.mapNotNull { p ->
        val vs = visitsByPlace[p.id].orEmpty()
        if (vs.isEmpty()) return@mapNotNull null
        val cat = vs.last().categoryId
        Row3(
            p.id, p.name, tree.path(cat).joinToString(" › ") { it.name },
            listOfNotNull(p.city?.takeIf { it.isNotBlank() }, p.country?.takeIf { it.isNotBlank() }).joinToString(", "),
            vs.sumOf { it.endMs - it.startMs }, vs.size, vs.maxOf { it.endMs }, tree.byId[cat]?.colorArgb ?: 0xFF9AA0A6,
        )
    }
    val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
    val shown = rows
        .filter { r -> words.all { w -> r.name.lowercase().contains(w) || r.path.lowercase().contains(w) || r.where.lowercase().contains(w) } }
        .let { list ->
            when (sort) {
                0 -> list.sortedByDescending { it.totalMs }
                1 -> list.sortedByDescending { it.visits }
                else -> list.sortedByDescending { it.lastMs }
            }
        }
    val notes by vm.notes.collectAsState()
    val names = places.associate { it.id to it.name }
    val foundNotes = if (words.isEmpty()) emptyList() else notes.filter { v -> "${v.note} ${names[v.placeId]}".lowercase().let { text -> words.all { it in text } } && words.any { it in v.note.orEmpty().lowercase() } }
    val dayFmt = DateTimeFormatter.ofPattern("d MMM yyyy")

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
        Text("All places", color = Ink, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("${rows.size} places, ${Fmt.duration(rows.sumOf { it.totalMs })} recorded", color = Quiet, fontSize = 13.sp)
        OutlinedTextField(
            query, { query = it }, singleLine = true,
            label = { Text("Search by name, category, town or note") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        )
        val sorts = listOf("Most time", "Most visits", "Recent")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
            sorts.forEachIndexed { i, label ->
                SegmentedButton(selected = sort == i, onClick = { sort = i }, shape = SegmentedButtonDefaults.itemShape(i, sorts.size)) { Text(label) }
            }
        }
        if (shown.isEmpty() && foundNotes.isEmpty()) Text(if (rows.isEmpty()) "No places recorded yet." else "Nothing matches \"$query\".", color = Quiet)
        Card {
            LazyColumn {
                items(foundNotes, key = { "note-${it.id}" }) { v ->
                    val at = Instant.ofEpochMilli(v.startMs).atZone(vm.zone)
                    Column(Modifier.fillMaxWidth().clickable { onDay(at.toLocalDate()) }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Text("“${v.note}”", color = Ink, fontSize = 14.sp, maxLines = 3)
                        Text("Note · ${names[v.placeId] ?: "Unknown place"} · ${dayFmt.format(at)}", color = Quiet, fontSize = 12.sp)
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                }
                items(shown, key = { it.id }) { r ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { onPlace(r.id) }.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.width(6.dp).height(36.dp).background(Fmt.color(r.color), RoundedCornerShape(3.dp)))
                        Column(Modifier.weight(1f)) {
                            Text(r.name, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(listOf(r.path, r.where).filter { it.isNotBlank() }.joinToString(" · "), color = Quiet, fontSize = 12.sp)
                            Text("${r.visits} visits · last ${dayFmt.format(Instant.ofEpochMilli(r.lastMs).atZone(vm.zone))}", color = Quiet, fontSize = 12.sp)
                        }
                        Text(Fmt.duration(r.totalMs), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                }
            }
        }
    }
}
