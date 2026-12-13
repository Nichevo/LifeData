package app.lifedata.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.Area
import app.lifedata.ui.DayMap
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.MapPin
import app.lifedata.ui.Quiet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Draw a border around a place by tapping its corners on the map. Anywhere inside then
 * counts as this place, and other saved places inside it are folded in.
 */
@Composable
fun AreaScreen(vm: MainViewModel, placeId: Long, onBack: () -> Unit) {
    val places by vm.places.collectAsState()
    val tree by vm.tree.collectAsState()
    val place = places.firstOrNull { it.id == placeId }
    if (place == null) { androidx.compose.runtime.LaunchedEffect(Unit) { if (places.isNotEmpty()) onBack() }; return }
    val corners = remember(placeId) { mutableStateListOf<Pair<Double, Double>>().apply { Area.decode(place.area)?.let { addAll(it) } } }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val nearby = places.filter { it.id != placeId && app.lifedata.core.Geo.distanceM(it.lat, it.lon, place.lat, place.lon) < 600 }
    val inside = if (corners.size >= 3) nearby.filter { it.area == null && Area.contains(corners, it.lat, it.lon) } else emptyList()

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
        Text("Border for ${place.name}", color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("Tap the map at each corner, going round the edge. Pinch and drag to move the map.", color = Quiet, fontSize = 13.sp)
        DayMap(
            route = emptyList(),
            pins = listOf(MapPin(place.lat, place.lon, 0xFFE07A2E, highlight = true)) +
                nearby.map { MapPin(it.lat, it.lon, if (it in inside) 0xFFE07A2E else (it.categoryId?.let { c -> tree.byId[c]?.colorArgb } ?: 0xFF9AA0A6)) } +
                corners.map { MapPin(it.first, it.second, 0xFF1A1A1A) },
            area = corners.toList(),
            onTap = { lat, lon -> corners.add(lat to lon); result = null },
            modifier = Modifier.fillMaxWidth().weight(1f).padding(vertical = 10.dp).clip(RoundedCornerShape(16.dp)),
        )
        Text(
            when {
                result != null -> result!!
                corners.size < 3 -> "${corners.size} of at least 3 corners"
                inside.isEmpty() -> "${corners.size} corners. Anywhere inside will count as ${place.name}."
                else -> "${corners.size} corners. ${inside.size} other ${if (inside.size == 1) "place" else "places"} inside (${inside.take(3).joinToString(", ") { it.name }}${if (inside.size > 3) "…" else ""}) will become ${place.name}."
            },
            color = Ink, fontSize = 13.sp,
        )
        OutlinedButton(onClick = {
            result = "Looking at your visits…"
            scope.launch {
                val b = withContext(Dispatchers.IO) { vm.repo.suggestBorder(place) }
                if (b == null) result = "Not enough recorded visits here yet to suggest a border. Try again after a few days."
                else { corners.clear(); corners.addAll(b); result = "Suggested from your last 60 days here. Adjust it with Undo or Clear, or tap to add corners, then Save." }
            }
        }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Suggest a border from my visits") }
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { if (corners.isNotEmpty()) corners.removeAt(corners.lastIndex) }, enabled = corners.isNotEmpty()) { Text("Undo") }
            OutlinedButton(onClick = { corners.clear(); result = null }, enabled = corners.isNotEmpty()) { Text("Clear") }
            Button(
                onClick = {
                    scope.launch {
                        val folded = withContext(Dispatchers.IO) { vm.repo.setPlaceArea(place, corners.toList()) }
                        result = if (corners.size < 3) "Border removed." else "Saved." + if (folded > 0) " $folded ${if (folded == 1) "place was" else "places were"} folded into ${place.name}." else ""
                    }
                },
                enabled = corners.size >= 3 || (corners.isEmpty() && place.area != null),
                modifier = Modifier.weight(1f),
            ) { Text(if (corners.isEmpty() && place.area != null) "Remove border" else "Save") }
        }
    }
}

/**
 * Draw a named zone inside a bordered place, such as your desk. Shown with the place's border
 * for reference. Indoors the phone is only good to roughly 20 to 40 m, so zones smaller than
 * that won't be told apart reliably.
 */
@Composable
fun ZoneScreen(vm: MainViewModel, placeId: Long, zoneName: String?, onBack: () -> Unit) {
    val places by vm.places.collectAsState()
    val place = places.firstOrNull { it.id == placeId }
    if (place == null) { androidx.compose.runtime.LaunchedEffect(Unit) { if (places.isNotEmpty()) onBack() }; return }
    val existing = app.lifedata.core.SiteBreakdown.decode(place.zones).firstOrNull { it.name == zoneName }
    val corners = remember(placeId, zoneName) { mutableStateListOf<Pair<Double, Double>>().apply { existing?.let { addAll(it.area) } } }
    var name by remember(zoneName) { mutableStateOf(zoneName ?: "Desk") }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val border = Area.decode(place.area).orEmpty()
    val others = app.lifedata.core.SiteBreakdown.decode(place.zones).filter { it.name != zoneName }

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
        Text(if (zoneName == null) "New zone in ${place.name}" else "Zone: $zoneName", color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        androidx.compose.material3.OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        Text("Tap the corners of the zone. Make it at least about 30 m across: indoors the phone is only accurate to roughly 20 to 40 m.",
            color = Quiet, fontSize = 12.5.sp, modifier = Modifier.padding(top = 6.dp))
        DayMap(
            route = emptyList(),
            routes = (listOf(if (border.size >= 3) border + border.first() else border) + others.map { it.area + it.area.first() }).map { it to 0xFF9AA0A6L },
            pins = corners.map { MapPin(it.first, it.second, 0xFF1A1A1A) },
            area = corners.toList().ifEmpty { null },
            onTap = { lat, lon -> corners.add(lat to lon); result = null },
            modifier = Modifier.fillMaxWidth().weight(1f).padding(vertical = 10.dp).clip(RoundedCornerShape(16.dp)),
        )
        OutlinedButton(onClick = {
            result = "Looking at where you sit still…"
            scope.launch {
                val z = withContext(Dispatchers.IO) { vm.repo.suggestZone(place) }
                if (z == null) result = "Not enough accurate fixes here yet to suggest a zone. Try again after a few days."
                else { corners.clear(); corners.addAll(z.first); result = "This is where you spent %.0f%% of your still time here in the last 30 days. Adjust it if needed, then Save.".format(z.second * 100) }
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("Suggest from where I sit longest") }
        Text(result ?: if (corners.size < 3) "${corners.size} of at least 3 corners" else "${corners.size} corners", color = Ink, fontSize = 13.sp)
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { if (corners.isNotEmpty()) corners.removeAt(corners.lastIndex) }, enabled = corners.isNotEmpty()) { Text("Undo") }
            if (zoneName != null) OutlinedButton(onClick = {
                scope.launch { withContext(Dispatchers.IO) { vm.repo.setPlaceZone(place, zoneName, zoneName, emptyList()) }; onBack() }
            }) { Text("Delete") }
            Button(
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { vm.repo.setPlaceZone(place, zoneName, name, corners.toList()) }
                        result = "Saved."
                        onBack()
                    }
                },
                enabled = corners.size >= 3 && name.isNotBlank(),
                modifier = Modifier.weight(1f),
            ) { Text("Save") }
        }
    }
}
