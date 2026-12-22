package app.lifedata.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.LifeDataApp
import app.lifedata.core.Route
import app.lifedata.core.Routes
import app.lifedata.core.TimeEntry
import app.lifedata.core.TripInfo
import app.lifedata.ui.Card
import app.lifedata.ui.DayMap
import app.lifedata.ui.Dot
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.MapPin
import app.lifedata.ui.Quiet
import app.lifedata.ui.SectionLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private const val DAYS = 180
private val clock = DateTimeFormatter.ofPattern("h:mm a")
private fun minuteOfDay(m: Int) = clock.format(LocalTime.of(m / 60, m % 60)).lowercase()

private fun routes(entries: List<TimeEntry>, trips: List<TripInfo>, zone: ZoneId) =
    Routes.of(entries, trips, System.currentTimeMillis() - DAYS * 86_400_000L, zone)

/** Trips you repeat, under the commute card. */
@Composable
fun RegularRoutes(vm: MainViewModel, entries: List<TimeEntry>, onRoute: (Long, Long) -> Unit) {
    val trips by vm.trips.collectAsState()
    val places by vm.places.collectAsState()
    // The visit you're in grows every minute, which changes no route.
    val found by produceState<List<Route>?>(null, entries.size, trips) { value = withContext(Dispatchers.Default) { routes(entries, trips, vm.zone) } }
    val list = found ?: return
    fun name(id: Long) = places.firstOrNull { it.id == id }?.name ?: "a place"
    SectionLabel("Regular routes (last 6 months)")
    Card {
        if (list.isEmpty()) Text("Any trip you've made at least ${Routes.MIN_RUNS} times between the same two places shows here.", Modifier.padding(14.dp), color = Quiet, fontSize = 14.sp)
        list.take(8).forEach { r ->
            Row(Modifier.fillMaxWidth().clickable { onRoute(r.fromId, r.toId) }.heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Dot(Fmt.color(modeColor(r.mode)))
                Column(Modifier.weight(1f)) {
                    Text("${name(r.fromId)} → ${name(r.toId)}", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text("${r.runs.size} trips · ${modeName(r.mode).lowercase()} · best ${Fmt.duration(r.bestMs)}, worst ${Fmt.duration(r.worstMs)}", color = Quiet, fontSize = 12.sp)
                }
                Text(Fmt.duration(r.usualMs) + "  ›", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** One repeated trip: the way you usually go, how long it takes by when you leave, and every time you've made it. */
@Composable
fun RouteScreen(vm: MainViewModel, fromId: Long, toId: Long, onTrip: (Long, Long) -> Unit, onBack: () -> Unit) {
    val entries by vm.entries.collectAsState()
    val trips by vm.trips.collectAsState()
    val places by vm.places.collectAsState()
    val db = (LocalContext.current.applicationContext as LifeDataApp).db
    val route by produceState<Route?>(null, entries.size, trips) {
        value = withContext(Dispatchers.Default) { routes(entries, trips, vm.zone).firstOrNull { it.fromId == fromId && it.toId == toId } }
    }
    // Of the recent runs, which still have their points, the one closest to the usual time shows the way you go.
    val track by produceState(emptyList<Pair<Double, Double>>(), route) {
        val r = route ?: return@produceState
        value = withContext(Dispatchers.IO) {
            r.runs.filter { it.mode == r.mode }.takeLast(10).sortedBy { kotlin.math.abs(it.ms - r.usualMs) }.firstNotNullOfOrNull { run ->
                val trip = db.trips().betweenNow(run.startMs, run.endMs).firstOrNull { it.startMs == run.startMs }
                trip?.track(db.points().between(run.startMs, run.endMs + 1))?.filter { it.accuracyM <= 50f }?.map { it.lat to it.lon }?.takeIf { it.size >= 5 }
            }.orEmpty()
        }
    }
    val from = places.firstOrNull { it.id == fromId }; val to = places.firstOrNull { it.id == toId }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        item {
            TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
            Text("${from?.name ?: "a place"} → ${to?.name ?: "a place"}", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        val r = route
        if (r == null) { item { Text("Working it out…", color = Quiet) }; return@LazyColumn }
        item {
            val color = modeColor(r.mode)
            Text("${r.runs.size} trips in the last 6 months, mostly ${modeName(r.mode).lowercase()}", color = Quiet, fontSize = 13.sp)
            DayMap(
                route = emptyList(), routes = listOf(track to color),
                pins = listOfNotNull(from?.let { MapPin(it.lat, it.lon, 0xFF1E7B44) }, to?.let { MapPin(it.lat, it.lon, 0xFFB3261E, highlight = true) }),
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(200.dp).clip(RoundedCornerShape(16.dp)),
            )
            Card(Modifier.padding(top = 12.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Usually ${Fmt.duration(r.usualMs)}", Modifier.weight(1f), color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text("${Fmt.duration(r.bestMs)} to ${Fmt.duration(r.worstMs)}", color = Quiet, fontSize = 13.sp)
                    }
                    val byTime = r.byDeparture
                    val quickest = byTime.minByOrNull { it.second }
                    if (byTime.size >= 2) {
                        val max = byTime.maxOf { it.second }.coerceAtLeast(1)
                        Canvas(Modifier.fillMaxWidth().height(90.dp).padding(top = 10.dp)) {
                            val gap = 6.dp.toPx(); val w = (size.width - gap * (byTime.size - 1)) / byTime.size
                            byTime.forEachIndexed { i, b ->
                                val h = size.height * b.second / max
                                drawRoundRect(Fmt.color(color).copy(alpha = if (b == quickest) 1f else 0.4f), Offset(i * (w + gap), size.height - h), Size(w, h), CornerRadius(4.dp.toPx()))
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                            Text("Leave ${minuteOfDay(byTime.first().first)}", Modifier.weight(1f), color = Quiet, fontSize = 11.sp)
                            Text(minuteOfDay(byTime.last().first), color = Quiet, fontSize = 11.sp)
                        }
                    }
                    val slow = r.byWeekday.maxByOrNull { it.value }?.takeIf { r.byWeekday.size >= 2 && it.value > r.usualMs }
                    val lines = listOfNotNull(
                        quickest?.takeIf { byTime.size >= 2 }?.let { "Quickest leaving around ${minuteOfDay(it.first)}, ${Fmt.duration(it.second)}." },
                        slow?.let { "Slowest on ${it.key.getDisplayName(TextStyle.FULL, Locale.getDefault())}s, ${Fmt.duration(it.value)}." },
                    )
                    if (lines.isNotEmpty()) Text(lines.joinToString(" "), Modifier.padding(top = 6.dp), color = Ink, fontSize = 13.sp)
                }
            }
            SectionLabel("Every time")
        }
        items(r.runs.reversed().take(100)) { run ->
            val at = Instant.ofEpochMilli(run.startMs).atZone(vm.zone)
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { onTrip(run.startMs, run.endMs) }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(DateTimeFormatter.ofPattern("EEE d MMM").format(at) + ", left " + Fmt.clock(run.startMs, vm.zone), color = Ink, fontSize = 14.sp)
                    if (run.mode != r.mode) Text(modeName(run.mode), color = Quiet, fontSize = 12.sp)
                }
                Text(Fmt.duration(run.ms) + "  ›", color = if (run.ms == r.bestMs) Fmt.color(0xFF1E7B44) else Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
