package app.lifedata.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.Period
import app.lifedata.ui.Accent
import app.lifedata.ui.Card
import app.lifedata.ui.Fmt
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import app.lifedata.ui.ScreenTitle
import app.lifedata.ui.SectionLabel
import app.lifedata.ui.TotalRow
import java.time.LocalDate

/** Category > group > group... > place, with time at each level for the chosen period. */
@Composable
fun DrillScreen(
    vm: MainViewModel, periodName: String, epochDay: Long, categoryId: Long,
    onGroup: (String, Long, Long) -> Unit, onPlace: (Long) -> Unit, onBack: () -> Unit,
) {
    val entries by vm.entries.collectAsState()
    val rollups by vm.rollups.collectAsState()
    val tree by vm.tree.collectAsState()
    val places by vm.places.collectAsState()
    val period = Period.valueOf(periodName)
    val date = LocalDate.ofEpochDay(epochDay)
    val node = tree.byId[categoryId] ?: return
    val path = tree.path(categoryId)
    var adding by remember { mutableStateOf(false) }

    val now = System.currentTimeMillis()
    val drill = rollups.drill(entries, date, period, categoryId, now)
    val groups = drill.groups
    val trips by vm.trips.collectAsState()
    val range = rollups.rangeContaining(date, period)
    val byMode = if (drill.travelMs <= 0) emptyList() else trips
        .map { it.mode to minOf(it.endMs, now, range.endMs(vm.zone)) - maxOf(it.startMs, range.startMs(vm.zone)) }.filter { it.second > 0 }
        .groupBy({ it.first }, { it.second }).map { (mode, ms) -> Triple(mode, ms.size, ms.sum()) }.sortedByDescending { it.third }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, null)
            Text(" Back")
        }
        Text(path.joinToString(" › ") { it.name }, color = Quiet, fontSize = 13.sp)
        ScreenTitle(node.name, "This ${period.name.lowercase()}: ${Fmt.duration(drill.totalMs)}")

        if (groups.isNotEmpty()) {
            SectionLabel("Groups")
            Card {
                groups.forEach { g ->
                    TotalRow(Fmt.color(g.category.colorArgb), g.category.name, Fmt.duration(g.ms), Fmt.delta(g.deltaMs),
                        onClick = { onGroup(periodName, epochDay, g.category.id) })
                }
            }
        }
        if (byMode.isNotEmpty()) {
            SectionLabel("Trips")
            Card {
                byMode.forEach { (mode, count, ms) -> TotalRow(Fmt.color(modeColor(mode)), "${modeName(mode)} ($count)", Fmt.duration(ms)) }
            }
        }
        if (drill.places.isNotEmpty() || byMode.isEmpty()) {
            SectionLabel("Places")
            Card {
                if (drill.places.isEmpty()) Text("No places here this ${period.name.lowercase()}.", Modifier.padding(14.dp), color = Quiet)
                drill.places.forEach { d ->
                    val name = places.firstOrNull { it.id == d.placeId }?.name ?: "Unknown place"
                    TotalRow(Fmt.color(node.colorArgb), "$name (${d.visits})", Fmt.duration(d.ms), onClick = { onPlace(d.placeId) })
                }
            }
        }
        OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            Text("+ New group in ${node.name}", color = Accent)
        }
    }

    if (adding) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("New group in ${node.name}") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("Name, e.g. Supermarkets") }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank()) vm.io { vm.repo.addGroup(name.trim(), categoryId, node.colorArgb) }
                    adding = false
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } },
        )
    }
}
