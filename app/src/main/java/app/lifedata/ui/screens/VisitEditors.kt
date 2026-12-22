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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.Geo
import app.lifedata.core.Span
import app.lifedata.core.VisitTimes
import app.lifedata.data.PlaceEntity
import app.lifedata.ui.Fmt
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

/** Pick a known place, nearest to [nearLat]/[nearLon] first, with a search box. */
@Composable
fun PlacePickerDialog(
    title: String, places: List<PlaceEntity>, nearLat: Double?, nearLon: Double?,
    onPick: (PlaceEntity) -> Unit, onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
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
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
