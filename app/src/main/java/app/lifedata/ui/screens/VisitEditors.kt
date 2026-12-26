package app.lifedata.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.Geo
import app.lifedata.core.Span
import app.lifedata.core.VisitTimes
import app.lifedata.data.PlaceEntity
import app.lifedata.ui.DayMap
import app.lifedata.ui.Fmt
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.MapPin
import app.lifedata.ui.Quiet
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun timeOf(ms: Long, zone: ZoneId): LocalTime = Instant.ofEpochMilli(ms).atZone(zone).toLocalTime()
private val weekday = DateTimeFormatter.ofPattern("EEE")
private fun dayAndTime(ms: Long, zone: ZoneId) = weekday.format(Instant.ofEpochMilli(ms).atZone(zone)) + " " + Fmt.clock(ms, zone)

/** Pick a start and end time. [resolve] works out which days they fall on; the line below says so. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeRangeDialog(
    title: String, startMs: Long, endMs: Long, zone: ZoneId, resolve: (LocalTime, LocalTime) -> Span,
    onSave: (Long, Long) -> Unit, onDismiss: () -> Unit,
) {
    val s0 = timeOf(startMs, zone); val e0 = timeOf(endMs, zone)
    val start = rememberTimePickerState(s0.hour, s0.minute, is24Hour = false)
    val end = rememberTimePickerState(e0.hour, e0.minute, is24Hour = false)
    var tab by remember { mutableIntStateOf(0) }
    val (sMs, eMs) = resolve(LocalTime.of(start.hour, start.minute), LocalTime.of(end.hour, end.minute))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                TabRow(selectedTabIndex = tab) {
                    Tab(tab == 0, onClick = { tab = 0 }, text = { Text("Start") })
                    Tab(tab == 1, onClick = { tab = 1 }, text = { Text("End") })
                }
                Spacer(Modifier.height(12.dp))
                if (tab == 0) TimeInput(start) else TimeInput(end)
                Text("${dayAndTime(sMs, zone)} to ${dayAndTime(eMs, zone)}, ${Fmt.duration(eMs - sMs)}", color = Quiet, fontSize = 13.sp)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(sMs, eMs) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Pick the moment to cut a visit in two. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitDialog(startMs: Long, endMs: Long, zone: ZoneId, onSplit: (Long) -> Unit, onDismiss: () -> Unit) {
    val mid = timeOf((startMs + endMs) / 2, zone)
    val at = rememberTimePickerState(mid.hour, mid.minute, is24Hour = false)
    val atMs = VisitTimes.firstAfter(startMs, LocalTime.of(at.hour, at.minute), zone)
    val ok = atMs in (startMs + 1) until endMs
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Split this visit") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Cut at what time? You'll get two visits you can then move or reclassify separately.", fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                TimeInput(at)
                if (ok) Text("Cut at ${dayAndTime(atMs, zone)}", color = Quiet, fontSize = 13.sp)
                else Text("Pick a time between ${dayAndTime(startMs, zone)} and ${dayAndTime(endMs, zone)}.", color = Color(0xFFB3261E), fontSize = 13.sp)
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onSplit(atMs) }) { Text("Split") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Pick a known place, nearest to [nearLat]/[nearLon] first, with a search box. With [onNew], a new one can be put on the map instead. */
@Composable
fun PlacePickerDialog(
    title: String, places: List<PlaceEntity>, nearLat: Double?, nearLon: Double?,
    onNew: ((name: String, lat: Double, lon: Double) -> Unit)? = null,
    onPick: (PlaceEntity) -> Unit, onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    if (adding && onNew != null) return NewPlaceDialog(query.trim(), nearLat, nearLon, onNew, onDismiss)
    fun dist(p: PlaceEntity) = if (nearLat == null || nearLon == null) 0.0 else Geo.distanceM(p.lat, p.lon, nearLat, nearLon)
    val shown = places
        .filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }
        .sortedWith(compareBy<PlaceEntity> { dist(it) }.thenBy { it.name })
        .take(100)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, label = { Text("Search places") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                if (shown.isEmpty()) Text("No places match.", color = Quiet)
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(shown, key = { it.id }) { p ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onPick(p) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.name, fontSize = 15.sp)
                                if (nearLat != null) Text(Fmt.distance(dist(p)) + " away", color = Quiet, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { if (onNew != null) TextButton(onClick = { adding = true }) { Text("A new place…") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Names a place LifeData doesn't know yet and puts it on the map, starting from [nearLat]/[nearLon]. */
@Composable
private fun NewPlaceDialog(typed: String, nearLat: Double?, nearLon: Double?, onAdd: (String, Double, Double) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(typed) }
    var spot by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    val near = if (nearLat != null && nearLon != null) nearLat to nearLon else null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("A new place") },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(if (spot == null) "Move the map and tap where it is." else "Tap again to move it.", Modifier.padding(vertical = 8.dp), color = Quiet, fontSize = 13.sp)
                DayMap(
                    route = emptyList(),
                    // Grey until you've tapped: that's only where the map starts.
                    pins = listOfNotNull(spot?.let { MapPin(it.first, it.second, 0xFF3B6FD8, highlight = true) } ?: near?.let { MapPin(it.first, it.second, 0xFF9AA0A6) }),
                    modifier = Modifier.fillMaxWidth().height(280.dp).clip(RoundedCornerShape(12.dp)),
                    onTap = { lat, lon -> spot = lat to lon },
                )
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank() && spot != null, onClick = { spot?.let { onAdd(name.trim(), it.first, it.second) } }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Asked before two places become one, because nothing can take them apart again. */
@Composable
fun MergeDialog(vm: MainViewModel, from: PlaceEntity, into: PlaceEntity, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val visits by remember(from.id) { vm.visitsForPlace(from.id) }.collectAsState(initial = null)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Merge into ${into.name}?") },
        text = {
            val n = visits?.size
            Text("${when (n) { null -> "The visits"; 1 -> "The one visit"; else -> "All $n visits" }} to ${from.name} will move to ${into.name}, and ${from.name} will be removed. " +
                "New visits there will count as ${into.name}. This can't be undone.")
        },
        confirmButton = { TextButton(onClick = { vm.io { vm.repo.mergePlaces(from, into); app.lifedata.feed.FeedPrefs(context).placeMerged(from.id, into.id) }; onClose() }) { Text("Merge") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
