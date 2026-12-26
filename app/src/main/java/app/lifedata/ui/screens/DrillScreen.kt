package app.lifedata.ui.screens

import app.lifedata.ui.More
import app.lifedata.ui.Less
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.Period
import app.lifedata.data.addGroup
import app.lifedata.ui.Accent
import app.lifedata.ui.Card
import app.lifedata.ui.Fmt
import app.lifedata.ui.HistoryChart
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.PeriodPicker
import app.lifedata.ui.Quiet
import app.lifedata.ui.ScreenTitle
import app.lifedata.ui.SectionLabel
import app.lifedata.ui.TotalRow
import app.lifedata.ui.barsAround
import app.lifedata.ui.historyCount
import app.lifedata.ui.names
import java.time.LocalDate

/** Category > group > group... > place, with time at each level for the chosen period. */
@Composable
fun DrillScreen(
    vm: MainViewModel, periodName: String, epochDay: Long, categoryId: Long,
    onGroup: (String, Long, Long) -> Unit, onPlace: (Long) -> Unit, onEdit: () -> Unit, onBack: () -> Unit,
) {
    val counted by vm.counted.collectAsState()
    val entries = counted.entries; val rollups = counted.rollups; val tree = counted.tree
    // Time worked from home comes in pieces of visits, so visits are counted from the whole ones.
    val whole by vm.entries.collectAsState()
    val onlyShown = categoryId == app.lifedata.core.HomeWork.ID
    val places by vm.places.collectAsState()
    val sleepApart = vm.shownTime.collectAsState().value.asleep.isNotEmpty()
    val opened = Period.valueOf(periodName)
    var period by rememberSaveable { mutableStateOf(opened) }
    var day by rememberSaveable { mutableLongStateOf(epochDay) }
    val date = LocalDate.ofEpochDay(day)
    val today = LocalDate.now(vm.zone)
    val names = rollups.names(period, date, today)
    val node = tree.byId[categoryId] ?: return
    val path = tree.path(categoryId)
    var adding by remember { mutableStateOf(false) }

    val now = System.currentTimeMillis()
    val drill = rollups.drill(entries, date, period, categoryId, now)
    val groups = drill.groups
    val visits = if (onlyShown) emptyMap() else rollups.drill(whole, date, period, categoryId, now).places.associate { it.placeId to it.visits }
    fun times(d: app.lifedata.core.DrillPlace): String {
        if (!onlyShown) return "${visits[d.placeId] ?: d.visits}"
        val r = rollups.rangeContaining(date, period)
        val n = app.lifedata.core.HomeWork.byDay(entries.filter { it.placeId == d.placeId }, rollups.days).keys.count { it >= r.start && it < r.endExclusive }
        return if (n == 1) "1 day" else "$n days"
    }
    val trips by vm.trips.collectAsState()
    val range = rollups.rangeContaining(date, period)
    val byMode = if (drill.travelMs <= 0) emptyList() else trips
        .map { it.mode to minOf(it.endMs, now, range.endMs(rollups.days)) - maxOf(it.startMs, range.startMs(rollups.days)) }.filter { it.second > 0 }
        .groupBy({ it.first }, { it.second }).map { (mode, ms) -> Triple(mode, ms.size, ms.sum()) }.sortedByDescending { it.third }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, null)
            Text(" Back")
        }
        Text(path.joinToString(" › ") { it.name }, color = Quiet, fontSize = 13.sp)
        ScreenTitle(node.name)
        PeriodPicker(period, (if (opened == Period.DAY) listOf(Period.DAY) else emptyList()) + listOf(Period.WEEK, Period.MONTH, Period.YEAR)) { period = it }
        Card(Modifier.padding(top = 10.dp)) {
            Column(Modifier.padding(14.dp)) {
                val mine = entries.filter { tree.isWithin(it.categoryId, categoryId) }
                HistoryChart("Per ${period.name.lowercase()}, last ${historyCount(period)}", rollups.barsAround(mine, date, today, period), date, today, period, rollups,
                    Fmt.color(node.colorArgb), entries.minOfOrNull { it.startMs }) { day = it.toEpochDay() }
                val matched = rollups.matched(entries, date, period, now)
                val was = rollups.totals(entries, date, period, parentId = node.parentId, upToMs = now, matched = matched).firstOrNull { it.category.id == categoryId }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text("${if (names.isCurrent) names.ago else names.title}: ${Fmt.duration(drill.totalMs)}", Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    was?.let { Text(Fmt.delta(it.deltaMs), color = deltaColor(it.deltaMs), fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
                }
                Text(matched.words(names, Fmt::duration) + if (sleepApart && categoryId == app.lifedata.core.CategoryTree.HOME_ID) " Time asleep is included here." else "", color = Quiet, fontSize = 12.sp)
            }
        }

        if (groups.isNotEmpty()) {
            SectionLabel("Groups")
            Card {
                groups.forEach { g ->
                    TotalRow(Fmt.color(g.category.colorArgb), g.category.name, Fmt.duration(g.ms), Fmt.delta(g.deltaMs),
                        onClick = { onGroup(period.name, day, g.category.id) })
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
                if (drill.places.isEmpty()) Text("No places here ${names.during}.", Modifier.padding(14.dp), color = Quiet)
                drill.places.forEach { d ->
                    val name = places.firstOrNull { it.id == d.placeId }?.name ?: "Unknown place"
                    TotalRow(Fmt.color(node.colorArgb), "$name (${times(d)})", Fmt.duration(d.ms), onClick = { onPlace(d.placeId) })
                }
            }
        }
        if (!onlyShown) OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            Text("+ New group in ${node.name}", color = Accent)
        }
        if (!onlyShown) TextButton(onClick = onEdit, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) { Text("Change ${node.name}: its name, colour or places") }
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
