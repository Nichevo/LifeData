package app.lifedata.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import app.lifedata.core.CategoryTree
import app.lifedata.data.PlaceEntity
import app.lifedata.data.PlaceToCheck
import app.lifedata.data.TripEntity
import app.lifedata.ui.Card
import app.lifedata.ui.CategoryPickerDialog
import app.lifedata.ui.DayMap
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.MapPin
import app.lifedata.ui.Quiet
import app.lifedata.ui.SectionLabel
import java.time.format.DateTimeFormatter

/** The few things LifeData couldn't work out, each settled in a tap or two. */
@Composable
fun NeedsALookScreen(vm: MainViewModel, onPlace: (Long) -> Unit, onTrip: (Long, Long) -> Unit, onBack: () -> Unit) {
    val look by vm.needsALook.collectAsState()
    val places by vm.places.collectAsState()
    val tree by vm.tree.collectAsState()
    var naming by remember { mutableStateOf<PlaceEntity?>(null) }
    var merging by remember { mutableStateOf<PlaceEntity?>(null) }
    var mergeInto by remember { mutableStateOf<Pair<PlaceEntity, PlaceEntity>?>(null) }
    var filing by remember { mutableStateOf<PlaceEntity?>(null) }
    var retyping by remember { mutableStateOf<TripEntity?>(null) }
    val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM")
    fun date(ms: Long) = dayFmt.format(vm.days.value.at(ms))
    fun about(p: PlaceToCheck) = "${p.visits} ${if (p.visits == 1) "visit" else "visits"}, ${Fmt.duration(p.ms)} · last ${date(p.lastMs)}"

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        item {
            TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
            Text("Needs a look", color = Ink, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text(if (look.size == 0) "Nothing needs a look. Anything LifeData can't work out will show here." else "${look.size} ${if (look.size == 1) "thing" else "things"}, most time first. None of it is urgent.",
                color = Quiet, fontSize = 13.sp)
        }
        section("Places without a name", look.unnamed, { "place-${it.place.id}" }) { p ->
            Thing(p.place.name, about(p), { onPlace(p.place.id) }) {
                Chip("Name it", true) { naming = p.place }
                Chip("Same as…") { merging = p.place }
                Chip("Fine") { vm.nameIsFine(p.place.id) }
            }
        }
        section("Filed under Other", look.other, { "other-${it.place.id}" }) { p ->
            Thing(p.place.name, about(p), { onPlace(p.place.id) }) {
                p.likely.forEachIndexed { i, id -> tree.byId[id]?.let { c -> Chip(c.name, i == 0) { vm.io { vm.repo.setPlaceCategory(p.place, id) } } } }
                Chip("More…") { filing = p.place }
                Chip("Other is right") { vm.io { vm.repo.setPlaceCategory(p.place, CategoryTree.OTHER_ID) } }
            }
        }
        section("Doubtful trips", look.trips, { "trip-${it.trip.id}" }) { t ->
            val trip = t.trip
            Thing("${modeName(modeOf(trip.mode))}, ${Fmt.distance(trip.distanceM)} in ${Fmt.duration(trip.endMs - trip.startMs)}",
                "${date(trip.startMs)}, ${Fmt.clock(trip.startMs, vm.zoneAt(trip.startMs))} · ${t.why}", { onTrip(trip.startMs, trip.endMs) }) {
                t.likely.forEachIndexed { i, m -> Chip(modeName(m), i == 0) { vm.io { vm.repo.setTripMode(trip, m) } } }
                Chip("More…") { retyping = trip }
                Chip("It's right") { vm.io { vm.repo.confirmTrip(trip) } }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }

    naming?.let { p ->
        var name by remember(p.id) { mutableStateOf(if (p.name.startsWith("Place near ")) "" else p.name) }
        AlertDialog(
            onDismissRequest = { naming = null },
            title = { Text("What is this place?") },
            text = {
                Column {
                    DayMap(route = emptyList(), pins = listOf(MapPin(p.lat, p.lon, 0xFF3B6FD8, highlight = true)), modifier = Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(12.dp)))
                    OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                }
            },
            // A name you've given is settled, even if it still looks like an address.
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { vm.io { vm.repo.renamePlace(p, name.trim()) }; vm.nameIsFine(p.id); naming = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { naming = null }) { Text("Cancel") } },
        )
    }
    merging?.let { p ->
        PlacePickerDialog("Same as…", places.filter { it.id != p.id }, p.lat, p.lon,
            onPick = { into -> mergeInto = p to into; merging = null }, onDismiss = { merging = null })
    }
    mergeInto?.let { (from, into) -> MergeDialog(vm, from, into) { mergeInto = null } }
    filing?.let { p ->
        CategoryPickerDialog(tree, "Category for ${p.name}", onPick = { vm.io { vm.repo.setPlaceCategory(p, it.id) }; filing = null }, onDismiss = { filing = null })
    }
    retyping?.let { t ->
        ModePicker(modeOf(t.mode), onPick = { m -> vm.io { vm.repo.setTripMode(t, m) }; retyping = null }, onDismiss = { retyping = null })
    }
}

private const val SHOWN = 20

private fun <T> LazyListScope.section(title: String, list: List<T>, key: (T) -> Any, row: @Composable (T) -> Unit) {
    if (list.isEmpty()) return
    item { SectionLabel(if (list.size > SHOWN) "$title ($SHOWN of ${list.size})" else title) }
    items(list.take(SHOWN), key = key) { row(it) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Thing(title: String, about: String, onOpen: () -> Unit, chips: @Composable () -> Unit) {
    Card(Modifier.padding(bottom = 8.dp)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            Column(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 4.dp)) {
                Text(title, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(about, color = Quiet, fontSize = 12.5.sp)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
        }
    }
}

@Composable
private fun Chip(label: String, likely: Boolean = false, onClick: () -> Unit) = FilterChip(selected = likely, onClick = onClick, label = { Text(label) })
