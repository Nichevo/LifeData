package app.lifedata.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.Geo
import app.lifedata.data.VisitEntity
import app.lifedata.ui.Card
import app.lifedata.ui.CategoryPickerDialog
import app.lifedata.ui.DayMap
import app.lifedata.ui.MapPin
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import app.lifedata.ui.SectionLabel
import app.lifedata.ui.TotalRow
import java.time.Instant
import java.time.format.DateTimeFormatter

@Composable
fun PlaceScreen(vm: MainViewModel, placeId: Long, onBack: () -> Unit, onDrawArea: (Long) -> Unit = {}) {
    val places by vm.places.collectAsState()
    val tree by vm.tree.collectAsState()
    val place = places.firstOrNull { it.id == placeId }
    val visits by vm.visitsForPlace(placeId).collectAsState(initial = emptyList())
    var name by remember(place?.name) { mutableStateOf(place?.name.orEmpty()) }
    var pickingPlaceCat by remember { mutableStateOf(false) }
    var pickingVisit by remember { mutableStateOf<VisitEntity?>(null) }
    var merging by remember { mutableStateOf(false) }

    if (place == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val monthStart = java.time.LocalDate.now(vm.zone).withDayOfMonth(1)
    val thisMonth = visits.filter { it.startMs >= vm.startOf(monthStart) }
    val catPath = place.categoryId?.let { tree.path(it).joinToString(" › ") { n -> n.name } } ?: "Not set"
    val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM")

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        item {
            TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back")
            }
            DayMap(
                route = emptyList(),
                pins = listOf(MapPin(place.lat, place.lon, place.categoryId?.let { tree.byId[it]?.colorArgb } ?: 0xFF9AA0A6, highlight = true)),
                modifier = Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(16.dp)).padding(bottom = 0.dp),
                area = app.lifedata.core.Area.decode(place.area),
            )
            OutlinedButton(onClick = { onDrawArea(place.id) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(if (place.area == null) "Draw a border around this place" else "Edit the border")
            }
            place.osmType?.takeIf { it != "none" }?.let { Text(it.replace("/", " · ").replace('_', ' '), Modifier.padding(top = 6.dp), color = Quiet, fontSize = 12.sp) }
            OutlinedTextField(
                name, { name = it }, label = { Text("Name") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                trailingIcon = {
                    if (name != place.name && name.isNotBlank()) TextButton(onClick = { vm.io { vm.repo.renamePlace(place, name.trim()) } }) { Text("Save") }
                },
            )
            Card(Modifier.padding(top = 12.dp)) {
                TotalRow(Fmt.color(place.categoryId?.let { tree.byId[it]?.colorArgb } ?: 0xFF9AA0A6), "Category", catPath, onClick = { pickingPlaceCat = true })
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Private zone", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text("Time is recorded, but the location is never exported or synced", color = Quiet, fontSize = 12.5.sp)
                    }
                    Switch(place.isPrivate, { vm.io { vm.repo.updatePlace(place.copy(isPrivate = it)) } })
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat("${thisMonth.size}", "visits this month", Modifier.weight(1f))
                Stat(Fmt.duration(thisMonth.sumOf { it.endMs - it.startMs }), "total this month", Modifier.weight(1f))
                Stat("${visits.size}", "visits ever", Modifier.weight(1f))
            }
            app.lifedata.core.PlaceStatsCalc.of(visits.map { it.startMs to it.endMs }, vm.zone)?.let { st ->
                val longDay = DateTimeFormatter.ofPattern("d MMM yyyy")
                fun day(ms: Long) = longDay.format(Instant.ofEpochMilli(ms).atZone(vm.zone))
                SectionLabel("All time")
                Card {
                    TotalRow(Fmt.color(0xFF3B6FD8), "Total time", Fmt.duration(st.totalMs))
                    TotalRow(Fmt.color(0xFF3B6FD8), "Average visit", Fmt.duration(st.averageMs))
                    TotalRow(Fmt.color(0xFF3B6FD8), "Longest visit", Fmt.duration(st.longestMs))
                    TotalRow(Fmt.color(0xFF7B5CD6), "First visit", day(st.firstMs))
                    TotalRow(Fmt.color(0xFF7B5CD6), "Last visit", day(st.lastMs))
                    TotalRow(Fmt.color(0xFFE07A2E), "Busiest day", st.busiestDay.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault()))
                    TotalRow(Fmt.color(0xFFE07A2E), "Usually arrive", java.time.LocalTime.of(st.usualArrivalHour, 0).format(DateTimeFormatter.ofPattern("h a")).lowercase())
                }
            }
            OutlinedButton(onClick = { merging = true }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) { Text("Merge with another place") }
            SectionLabel("Visits")
        }
        items(visits.take(100)) { v ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { pickingVisit = v }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(dayFmt.format(Instant.ofEpochMilli(v.startMs).atZone(vm.zone)) + ", " + Fmt.clock(v.startMs, vm.zone) + " to " + Fmt.clock(v.endMs, vm.zone), color = Ink, fontSize = 14.sp)
                    v.note?.let { Text(it, color = Ink, fontSize = 12.5.sp) }
                    v.categoryOverrideId?.let { Text("Filed under " + tree.path(it).joinToString(" › ") { n -> n.name }, color = Quiet, fontSize = 12.sp) }
                }
                Text(Fmt.duration(v.endMs - v.startMs), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { pickingVisit = v }) { Text("Reclassify") }
            }
        }
    }

    if (pickingPlaceCat) CategoryPickerDialog(tree, "Category for ${place.name}",
        onPick = { vm.io { vm.repo.updatePlace(place.copy(categoryId = it.id, categoryUserSet = true)) }; pickingPlaceCat = false },
        onDismiss = { pickingPlaceCat = false })
    pickingVisit?.let { v ->
        CategoryPickerDialog(tree, "Reclassify this visit only",
            onPick = { vm.io { vm.repo.reclassifyVisit(v, it.id) }; pickingVisit = null },
            onDismiss = { pickingVisit = null })
    }
    if (merging) {
        val nearby = places.filter { it.id != place.id }
            .sortedBy { Geo.distanceM(it.lat, it.lon, place.lat, place.lon) }.take(15)
        AlertDialog(
            onDismissRequest = { merging = false },
            title = { Text("Merge ${place.name} into…") },
            text = {
                LazyColumn {
                    items(nearby) { other ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable {
                            vm.io { vm.repo.mergePlaces(place, other) }; merging = false; onBack()
                        }, verticalAlignment = Alignment.CenterVertically) {
                            Text(other.name, Modifier.weight(1f))
                            Text(Fmt.distance(Geo.distanceM(other.lat, other.lon, place.lat, place.lon)), color = Quiet, fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { merging = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier) {
    Card(modifier) {
        Column(Modifier.padding(10.dp)) {
            Text(value, color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(label, color = Quiet, fontSize = 12.sp)
        }
    }
}
