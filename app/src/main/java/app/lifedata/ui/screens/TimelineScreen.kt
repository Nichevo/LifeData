package app.lifedata.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.data.TripEntity
import app.lifedata.data.VisitEntity
import app.lifedata.ui.CategoryPickerDialog
import app.lifedata.ui.DayMap
import app.lifedata.ui.MapPin
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.Line
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import app.lifedata.ui.ScreenTitle
import java.time.format.DateTimeFormatter

@Composable
fun TimelineScreen(vm: MainViewModel, onPlace: (Long) -> Unit) {
    val day by vm.day.collectAsState()
    val visits by vm.dayVisits.collectAsState()
    val trips by vm.dayTrips.collectAsState()
    val places by vm.places.collectAsState()
    val tree by vm.tree.collectAsState()
    val points by vm.dayPoints.collectAsState()
    var selected by remember { mutableStateOf<VisitEntity?>(null) }
    var picking by remember { mutableStateOf<VisitEntity?>(null) }

    val items: List<Any> = (visits + trips).sortedBy { if (it is VisitEntity) it.startMs else (it as TripEntity).startMs }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        ScreenTitle("Timeline", day.format(DateTimeFormatter.ofPattern("EEEE d MMMM")))
        val pins = visits.mapNotNull { v ->
            places.firstOrNull { it.id == v.placeId }?.let { p -> MapPin(p.lat, p.lon, tree.byId[vm.categoryOf(v)]?.colorArgb ?: 0xFF9AA0A6) }
        }
        DayMap(
            route = points.filter { it.accuracyM <= 100 }.map { it.lat to it.lon },
            pins = pins,
            modifier = Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(16.dp)),
        )
        Spacer(Modifier.height(12.dp))
        if (items.isEmpty()) {
            Text("No visits yet for this day.", color = Quiet)
            TextButton(onClick = { vm.reprocessDay() }) { Text("Re-check recorded points") }
        }
        LazyColumn(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp))) {
            items(items) { item ->
                when (item) {
                    is VisitEntity -> {
                        val place = places.firstOrNull { it.id == item.placeId }
                        val color = Fmt.color(tree.byId[vm.categoryOf(item)]?.colorArgb ?: 0xFF9AA0A6)
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { selected = item }.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(Modifier.width(6.dp).height(36.dp).background(color, RoundedCornerShape(3.dp)))
                            Column(Modifier.weight(1f)) {
                                Text(if (place?.isPrivate == true) "${place.name} (private)" else place?.name ?: "Unknown place", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text("${Fmt.clock(item.startMs, vm.zone)} to ${Fmt.clock(item.endMs, vm.zone)}", color = Quiet, fontSize = 12.5.sp)
                            }
                            Text(Fmt.duration(item.endMs - item.startMs), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    is TripEntity -> Row(
                        Modifier.fillMaxWidth().background(Color(0xFFFAFAF8)).padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.width(6.dp).height(20.dp).background(Color(0xFF1F9A8A), RoundedCornerShape(3.dp)))
                        Text("${item.mode.lowercase().replaceFirstChar { it.uppercase() }}, ${Fmt.distance(item.distanceM)}", Modifier.weight(1f), color = Color(0xFF4A4F55), fontSize = 13.sp)
                        Text(Fmt.duration(item.endMs - item.startMs), color = Color(0xFF4A4F55), fontSize = 13.sp)
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
            }
        }
    }

    selected?.let { v ->
        val place = places.firstOrNull { it.id == v.placeId }
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(place?.name ?: "Visit") },
            text = {
                Column {
                    place?.let { p ->
                        DayMap(
                            route = points.filter { it.timeMs in v.startMs..v.endMs && it.accuracyM <= 100 }.map { it.lat to it.lon },
                            pins = listOf(MapPin(p.lat, p.lon, tree.byId[vm.categoryOf(v)]?.colorArgb ?: 0xFF9AA0A6, highlight = true)),
                            modifier = Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)),
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    Text("${Fmt.clock(v.startMs, vm.zone)} to ${Fmt.clock(v.endMs, vm.zone)}, ${Fmt.duration(v.endMs - v.startMs)}")
                    Text("Category: ${tree.path(vm.categoryOf(v)).joinToString(" › ") { it.name }}")
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { picking = v; selected = null }) { Text("Reclassify") }
                    TextButton(onClick = { selected = null; onPlace(v.placeId) }) { Text("Place") }
                }
            },
            dismissButton = { TextButton(onClick = { vm.io { vm.repo.deleteVisit(v) }; selected = null }) { Text("Delete") } },
        )
    }
    picking?.let { v ->
        CategoryPickerDialog(tree, "Reclassify this visit", onPick = { vm.io { vm.repo.reclassifyVisit(v, it.id) }; picking = null }, onDismiss = { picking = null })
    }
}
