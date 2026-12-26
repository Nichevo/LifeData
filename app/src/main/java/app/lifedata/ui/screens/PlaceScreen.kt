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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.Geo
import app.lifedata.core.Period
import app.lifedata.data.VisitEntity
import app.lifedata.ui.Card
import app.lifedata.ui.CategoryPickerDialog
import app.lifedata.ui.DayMap
import app.lifedata.ui.MapPin
import app.lifedata.ui.Fmt
import app.lifedata.ui.HistoryChart
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import app.lifedata.ui.SectionLabel
import app.lifedata.ui.TotalRow
import app.lifedata.ui.barsAround
import app.lifedata.ui.names
import java.time.Instant
import java.time.format.DateTimeFormatter

@Composable
fun PlaceScreen(vm: MainViewModel, placeId: Long, onBack: () -> Unit, onDrawArea: (Long) -> Unit = {}, onZone: (Long, String?) -> Unit = { _, _ -> }, onTimesheet: () -> Unit = {}) {
    val places by vm.places.collectAsState()
    val tree by vm.tree.collectAsState()
    val place = places.firstOrNull { it.id == placeId }
    val visits by vm.visitsForPlace(placeId).collectAsState(initial = emptyList())
    var name by remember(place?.name) { mutableStateOf(place?.name.orEmpty()) }
    var pickingPlaceCat by remember { mutableStateOf(false) }
    var pickingVisit by remember { mutableStateOf<VisitEntity?>(null) }
    var merging by remember { mutableStateOf(false) }
    var mergeInto by remember { mutableStateOf<app.lifedata.data.PlaceEntity?>(null) }

    if (place == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val days by vm.days.collectAsState()
    val monthStart = days.startOf(java.time.LocalDate.now(vm.zone).withDayOfMonth(1))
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
            if (place.area != null) SiteSection(vm, place, visits, onZone)
            if (place.area != null || place.categoryId?.let { tree.isWithin(it, app.lifedata.core.CategoryTree.WORK_ID) } == true) {
                OutlinedButton(onClick = onTimesheet, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Timesheet: in, out and hours for each day") }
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
                    Switch(place.isPrivate, { vm.io { vm.repo.setPlacePrivate(place, it) } })
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat("${visits.count { it.startMs >= monthStart }}", "visits this month", Modifier.weight(1f))
                Stat(Fmt.duration(visits.sumOf { (it.endMs - maxOf(it.startMs, monthStart)).coerceAtLeast(0) }), "total this month", Modifier.weight(1f))
                Stat("${visits.size}", "visits ever", Modifier.weight(1f))
            }
            PlaceHistory(vm, place, place.categoryId?.let { tree.byId[it]?.colorArgb } ?: 0xFF9AA0A6)
            app.lifedata.core.PlaceStatsCalc.of(visits.map { it.startMs to it.endMs }, days)?.let { st ->
                val longDay = DateTimeFormatter.ofPattern("d MMM yyyy")
                fun day(ms: Long) = longDay.format(days.at(ms))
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
                    Text(dayFmt.format(Instant.ofEpochMilli(v.startMs).atZone(Fmt.placeZone(place.zone, v.startMs, vm.zone) ?: vm.zone)) + ", " + Fmt.clocks(v.startMs, v.endMs, place.zone, vm.zone), color = Ink, fontSize = 14.sp)
                    v.note?.let { Text(it, color = Ink, fontSize = 12.5.sp) }
                    v.categoryOverrideId?.let { Text("Filed under " + tree.path(it).joinToString(" › ") { n -> n.name }, color = Quiet, fontSize = 12.sp) }
                }
                Text(Fmt.duration(v.endMs - v.startMs), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { pickingVisit = v }) { Text("Reclassify") }
            }
        }
    }

    if (pickingPlaceCat) CategoryPickerDialog(tree, "Category for ${place.name}",
        onPick = { vm.io { vm.repo.setPlaceCategory(place, it.id) }; pickingPlaceCat = false },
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
                        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { mergeInto = other; merging = false }, verticalAlignment = Alignment.CenterVertically) {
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
    // Once merged this place is gone, which closes the screen.
    mergeInto?.let { MergeDialog(vm, place, it) { mergeInto = null } }
}

/** Time or visits here, month by month. */
@Composable
private fun PlaceHistory(vm: MainViewModel, place: app.lifedata.data.PlaceEntity, colorArgb: Long) {
    val entries by vm.entries.collectAsState()
    val rollups by vm.rollups.collectAsState()
    var byVisits by rememberSaveable { mutableStateOf(true) }
    val today = java.time.LocalDate.now(vm.zone)
    var day by rememberSaveable { mutableStateOf<Long?>(null) }
    val date = day?.let(java.time.LocalDate::ofEpochDay) ?: today
    val bars = rollups.barsAround(entries.filter { it.placeId == place.id }, date, today, Period.MONTH)
    val names = rollups.names(Period.MONTH, date, today)
    Card(Modifier.padding(top = 12.dp)) {
        Column(Modifier.padding(14.dp)) {
            HistoryChart(if (byVisits) "Visits per month" else "Time per month", bars, date, today, Period.MONTH, rollups, Fmt.color(colorArgb), entries.minOfOrNull { it.startMs }, byVisits) { day = it.toEpochDay() }
            bars.firstOrNull { date >= it.range.start && date < it.range.endExclusive }?.let {
                Text("${if (names.isCurrent) names.ago else names.title}: ${it.visits} ${if (it.visits == 1) "visit" else "visits"}, ${Fmt.duration(it.ms)}", Modifier.padding(vertical = 8.dp), color = Ink, fontSize = 14.sp)
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(selected = !byVisits, onClick = { byVisits = false }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("Time") }
                SegmentedButton(selected = byVisits, onClick = { byVisits = true }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("Visits") }
            }
        }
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


/** Zones inside a bordered place, and this week's split: in each zone, elsewhere on site, walking. */
@Composable
private fun SiteSection(vm: MainViewModel, place: app.lifedata.data.PlaceEntity, visits: List<VisitEntity>, onZone: (Long, String?) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val zones = app.lifedata.core.SiteBreakdown.decode(place.zones)
    val weekStart = vm.startOf(java.time.LocalDate.now(vm.zone).with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)))
    val weekVisits = visits.filter { it.endMs > weekStart }
    var week by remember { mutableStateOf<List<app.lifedata.core.SiteResult>?>(null) }
    LaunchedEffect(place.zones, weekVisits.size) {
        week = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val db = (context.applicationContext as app.lifedata.LifeDataApp).db
            weekVisits.map { v ->
                val s = maxOf(v.startMs, weekStart); val e = minOf(v.endMs, System.currentTimeMillis())
                val pts = db.points().between(s, e + 1).map { app.lifedata.core.TrackPoint(it.timeMs, it.lat, it.lon, it.accuracyM, it.speedMps, null) }
                app.lifedata.core.SiteBreakdown.of(pts, s, e, zones)
            }
        }
    }
    SectionLabel("Inside ${place.name}")
    Card {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            week?.let { rs ->
                val walkMs = rs.sumOf { it.walkMs }; val walkM = rs.sumOf { it.walkM }
                Text("This week", color = Quiet, fontSize = 12.sp)
                zones.forEach { z -> SiteRow(z.name, Fmt.duration(rs.sumOf { it.zoneMs[z.name] ?: 0L })) }
                SiteRow(if (zones.isEmpty()) "On site" else "Elsewhere on site", Fmt.duration(rs.sumOf { it.elsewhereMs }))
                SiteRow("Walking around", "${Fmt.duration(walkMs)} · ${Fmt.distance(walkM)} in ${rs.sumOf { it.walks.size }} walks")
            }
            Text("Zones", color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
            zones.forEach { z ->
                Row(Modifier.fillMaxWidth().clickable { onZone(place.id, z.name) }.padding(vertical = 8.dp)) {
                    Text(z.name, color = Ink, fontSize = 15.sp, modifier = Modifier.weight(1f)); Text("Edit", color = Quiet, fontSize = 13.sp)
                }
            }
            OutlinedButton(onClick = { onZone(place.id, null) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text(if (zones.isEmpty()) "Add a zone, e.g. your desk" else "Add another zone")
            }
            Text("Zones are judged from the phone's location indoors, which is good to roughly 20 to 40 m, and while you sit still the phone checks in every few minutes. Treat desk time as a close estimate.",
                color = Quiet, fontSize = 11.5.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun SiteRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, color = Ink, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(value, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}
