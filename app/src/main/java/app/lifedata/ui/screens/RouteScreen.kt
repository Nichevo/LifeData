package app.lifedata.ui.screens

import app.lifedata.ui.tone
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import app.lifedata.core.Journey
import app.lifedata.core.LocalDays
import app.lifedata.core.Route
import app.lifedata.core.Routes
import app.lifedata.core.TravelMode
import app.lifedata.data.PlaceEntity
import app.lifedata.data.RouteOffer
import app.lifedata.data.RouteRuleEntity
import app.lifedata.data.setRouteRule
import app.lifedata.data.setTripModes
import app.lifedata.data.toCore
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
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private const val DAYS = 180
private val clock = DateTimeFormatter.ofPattern("h:mm a")
private fun minuteOfDay(m: Int) = clock.format(LocalTime.of(m / 60, m % 60)).lowercase()

private fun routes(journeys: List<Journey>, days: LocalDays) = Routes.of(journeys, System.currentTimeMillis() - DAYS * 86_400_000L, days)

/** Journeys you repeat, under the commute card. */
@Composable
fun RegularRoutes(vm: MainViewModel, onRoute: (Long, Long) -> Unit) {
    val journeys by vm.journeys.collectAsState()
    val places by vm.places.collectAsState()
    val found by produceState<List<Route>?>(null, journeys) { journeys?.let { value = withContext(Dispatchers.Default) { routes(it, vm.days.value) } } }
    val rules by vm.routeRules.collectAsState()
    val list = found ?: return
    fun name(id: Long) = places.firstOrNull { it.id == id }?.name ?: "a place"
    SectionLabel("Regular routes (last 6 months)")
    Card {
        if (list.isEmpty()) Text("Any journey you've made at least ${Routes.MIN_RUNS} times between the same two places shows here.", Modifier.padding(14.dp), color = Quiet, fontSize = 14.sp)
        list.take(8).forEach { r ->
            Row(Modifier.fillMaxWidth().clickable { onRoute(r.fromId, r.toId) }.heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Dot(Fmt.color(modeColor(r.mode)))
                Column(Modifier.weight(1f)) {
                    Text("${name(r.fromId)} → ${name(r.toId)}", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text("${r.runs.size} journeys · ${modeName(r.mode).lowercase()} · best ${Fmt.duration(r.bestMs)}, worst ${Fmt.duration(r.worstMs)}", color = Quiet, fontSize = 12.sp)
                    rules.modeFor(r.fromId, r.toId)?.let {
                        Text("Always ${modeName(it)}", Modifier.padding(top = 3.dp).background(tone(0xFFE6F2EA, 0xFF1D3527), RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 1.dp), color = tone(0xFF1E5B35, 0xFFA6E0BA), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Text(Fmt.duration(r.usualMs) + "  ›", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** After you correct a trip on a route you repeat: remember it, so you don't have to again. */
@Composable
internal fun RouteOfferCard(vm: MainViewModel, o: RouteOffer, places: List<PlaceEntity>, onDone: () -> Unit) {
    fun name(id: Long) = places.firstOrNull { it.id == id }?.name ?: "a place"
    var always by remember(o) { mutableStateOf(true) }
    var earlier by remember(o) { mutableStateOf(o.earlier.isNotEmpty()) }
    val n = o.earlier.size
    Card(Modifier.padding(top = 10.dp)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Text("Always ${modeName(o.mode)} between ${name(o.fromId)} and ${name(o.toId)}?", color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            if (n > 0) {
                val slow = "%.0f".format(o.slowestKmh); val fast = "%.0f".format(o.fastestKmh)
                Text("LifeData called ${if (n == 1) "1 other trip" else "$n other trips"} on this route ${modeName(o.was)} too, at ${if (slow == fast) slow else "$slow to $fast"} km/h.", Modifier.padding(top = 2.dp), color = Quiet, fontSize = 13.sp)
            }
            Tick("From now on, in both directions", always) { always = it }
            if (n > 0) Tick(if (n == 1) "Change that trip as well" else "Change those $n trips as well", earlier) { earlier = it }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDone, modifier = Modifier.weight(1f)) { Text("Just this one") }
                Button(enabled = always || earlier, onClick = {
                    vm.io {
                        if (always) vm.repo.setRouteRule(o.fromId, o.toId, o.mode)
                        if (earlier) vm.repo.setTripModes(o.earlier, o.mode)
                    }
                    onDone()
                }, modifier = Modifier.weight(1f)) { Text(if (always) "Yes, always" else "Change them") }
            }
        }
    }
}

@Composable
private fun Tick(text: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { onChange(!on) }, verticalAlignment = Alignment.CenterVertically,
) { Checkbox(on, onChange); Text(text, color = Ink, fontSize = 14.sp) }

/** Which type every trip between two places gets, or none. */
@Composable
private fun RuleCard(vm: MainViewModel, fromId: Long, toId: Long, rule: TravelMode?, usual: TravelMode) {
    var picking by remember { mutableStateOf(false) }
    Card(Modifier.padding(top = 12.dp)) {
        Column(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)) {
            Text(rule?.let { "Always ${modeName(it)}, both ways" } ?: "Judged each time", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(if (rule == null) "LifeData works out how you travelled for each trip." else "For new trips. One that's clearly different, such as 60 km/h on a bike route, is still judged on its own.",
                Modifier.padding(end = 8.dp), color = Quiet, fontSize = 12.5.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (rule != null) OutlinedButton(onClick = { vm.io { vm.repo.setRouteRule(fromId, toId, null) } }) { Text("Judge each time") }
                else if (usual != TravelMode.UNKNOWN) OutlinedButton(onClick = { vm.io { vm.repo.setRouteRule(fromId, toId, usual) } }) { Text("Always ${modeName(usual)}") }
                TextButton(onClick = { picking = true }) { Text("Another type…") }
            }
        }
    }
    if (picking) ModePicker(rule ?: usual, onPick = { m -> vm.io { vm.repo.setRouteRule(fromId, toId, m) }; picking = false }, onDismiss = { picking = false })
}

private fun List<RouteRuleEntity>.modeFor(from: Long, to: Long): TravelMode? = mapNotNull { it.toCore() }.lastOrNull { it.covers(from, to) }?.mode

/** One repeated journey: the way you usually go, how long it takes by when you leave, and every time you've made it. */
@Composable
fun RouteScreen(vm: MainViewModel, fromId: Long, toId: Long, onTrip: (Long, Long) -> Unit, onJourney: (Long) -> Unit, onBack: () -> Unit) {
    val journeys by vm.journeys.collectAsState()
    val places by vm.places.collectAsState()
    val rules by vm.routeRules.collectAsState()
    val db = (LocalContext.current.applicationContext as LifeDataApp).db
    val route by produceState<Route?>(null, journeys) {
        journeys?.let { all -> value = withContext(Dispatchers.Default) { routes(all, vm.days.value).firstOrNull { it.fromId == fromId && it.toId == toId } } }
    }
    // Of the recent runs, which still have their points, the one closest to the usual time shows the way you go.
    val tracks by produceState(emptyList<Pair<List<Pair<Double, Double>>, Long>>(), route) {
        val r = route ?: return@produceState
        value = r.runs.filter { it.mode == r.mode }.takeLast(10).sortedBy { kotlin.math.abs(it.span.ms - r.usualMs) }
            .firstNotNullOfOrNull { run -> journeyTracks(db, run).takeIf { t -> t.size == run.legs.size && t.sumOf { it.first.size } >= 5 } }.orEmpty()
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
            Text("${r.runs.size} journeys in the last 6 months, mostly ${modeName(r.mode).lowercase()}", color = Quiet, fontSize = 13.sp)
            DayMap(
                route = emptyList(), routes = tracks,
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
            if (r.ways.size > 1 || r.ways.any { it.typical.hasLegs }) Card(Modifier.padding(top = 12.dp)) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    val longest = r.ways.maxOf { it.typical.span.ms }
                    r.ways.forEach { w ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(modeName(w.mode), Modifier.width(72.dp), color = Quiet, fontSize = 13.sp)
                            LegStrip(w.typical, Modifier.weight(1f), longest)
                            Text(Fmt.duration(w.typical.span.ms), Modifier.padding(start = 10.dp), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Text("Usual time, door to door, walks and waits included.", Modifier.padding(top = 4.dp), color = Quiet, fontSize = 12.sp)
                }
            }
            RuleCard(vm, fromId, toId, rules.modeFor(fromId, toId), r.mode)
            SectionLabel("Every time")
        }
        items(r.runs.reversed().take(100)) { run ->
            val at = vm.days.value.at(run.span.startMs)
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { if (run.hasLegs) onJourney(run.span.startMs) else onTrip(run.span.startMs, run.span.endMs) }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(DateTimeFormatter.ofPattern("EEE d MMM").format(at) + ", left " + Fmt.clock(run.span.startMs, at.zone), color = Ink, fontSize = 14.sp)
                    if (run.mode != r.mode || run.hasLegs) Text(journeyWays(run), color = Quiet, fontSize = 12.sp)
                }
                Text(Fmt.duration(run.span.ms) + "  ›", color = if (run.span.ms == r.bestMs) Fmt.color(0xFF1E7B44) else Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
