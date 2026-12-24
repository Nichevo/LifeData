package app.lifedata.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.LifeDataApp
import app.lifedata.core.Journey
import app.lifedata.core.JourneyLeg
import app.lifedata.core.JourneyWait
import app.lifedata.core.Span
import app.lifedata.core.TravelMode
import app.lifedata.core.TripStats
import app.lifedata.data.AppDatabase
import app.lifedata.data.PlaceEntity
import app.lifedata.ui.Card
import app.lifedata.ui.DayMap
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.MapPin
import app.lifedata.ui.Quiet
import app.lifedata.ui.SectionLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter

private const val WAITING = 0xFFD9DADC

/** "Home to Work". Either end can be somewhere LifeData doesn't know. */
internal fun journeyName(j: Journey, places: List<PlaceEntity>): String {
    fun name(id: Long?) = places.firstOrNull { it.id == id }?.name
    val from = name(j.fromId); val to = name(j.toId)
    return when {
        from != null && from == to -> "Out from $from and back"
        from != null && to != null -> "$from to $to"
        to != null -> "To $to"
        from != null -> "From $from"
        else -> "A journey"
    }
}

/** "Walk, train, walk" */
internal fun journeyWays(j: Journey): String = j.legs.map {
    when (it.mode) {
        TravelMode.WALKING -> "walk"; TravelMode.RUNNING -> "run"; TravelMode.CYCLING -> "bike"; TravelMode.DRIVING -> "drive"
        TravelMode.FLYING -> "flight"; TravelMode.UNKNOWN -> "trip"; else -> modeName(it.mode).lowercase()
    }
}.joinToString(", ").replaceFirstChar { it.uppercase() }

/** The legs and the waits between them, in time order: the leg or the wait is null. */
private fun parts(j: Journey): List<Pair<JourneyLeg?, JourneyWait?>> =
    (j.legs.map { it to null } + j.waits.map { null to it }).sortedBy { (l, w) -> (l?.span ?: w!!.span).startMs }

/** A journey as a strip, each leg in its colour and as long as it took. [longestMs] sets several strips to one scale. */
@Composable
internal fun LegStrip(j: Journey, modifier: Modifier = Modifier, longestMs: Long = j.span.ms) {
    val whole = longestMs.coerceAtLeast(j.span.ms).coerceAtLeast(1)
    // A one-minute leg still has to be seen.
    fun part(ms: Long) = (ms.toFloat() / whole).coerceAtLeast(0.03f)
    Row(modifier.height(8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        parts(j).forEach { (leg, wait) ->
            Box(Modifier.weight(part((leg?.span ?: wait!!.span).ms)).height(8.dp).background(Fmt.color(leg?.let { modeColor(it.mode) } ?: WAITING), RoundedCornerShape(3.dp)))
        }
        val rest = 1f - j.span.ms.toFloat() / whole
        if (rest > 0.01f) Spacer(Modifier.weight(rest))
    }
}

/** One line on Timeline for several ways of travelling in a row. Tap it to open or close the legs. */
@Composable
internal fun JourneyRow(
    j: Journey, places: List<PlaceEntity>, open: Boolean, /** How much of a stretch falls on the day shown. */ msOnDay: (Span) -> Long, clocks: (Span) -> String,
    onToggle: () -> Unit, onLeg: (JourneyLeg) -> Unit, onWait: (JourneyWait) -> Unit, onOpen: () -> Unit,
) = Column(Modifier.fillMaxWidth().background(Color(0xFFFAFAF8))) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(journeyName(j, places), Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(Fmt.duration(msOnDay(j.span)) + if (open) "  ⌄" else "  ›", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        LegStrip(j, Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp))
        Text(journeyWays(j) + " · " + Fmt.distance(j.distanceM) + if (j.waitingMs >= 60_000L) " · ${Fmt.duration(j.waitingMs)} waiting" else "", color = Quiet, fontSize = 12.5.sp)
    }
    if (open) {
        parts(j).forEach { (leg, wait) ->
            val span = leg?.span ?: wait!!.span
            val tap = if (leg != null) ({ onLeg(leg) }) else wait!!.visitId?.let { { onWait(wait) } }
            LegRow(
                leg?.mode, leg?.let { "${modeName(it.mode)}, ${Fmt.distance(it.distanceM)}" } ?: ("Waiting" + (places.firstOrNull { it.id == wait!!.placeId }?.let { " at ${it.name}" } ?: "")),
                clocks(span), Fmt.duration(msOnDay(span)), Modifier.padding(start = 14.dp), tap,
            )
        }
        TextButton(onClick = onOpen, modifier = Modifier.padding(start = 14.dp)) { Text("See the whole way there") }
    }
}

@Composable
private fun LegRow(mode: TravelMode?, title: String, detail: String, time: String, modifier: Modifier = Modifier, onClick: (() -> Unit)?, bold: Boolean = false) = Row(
    Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 6.dp).then(modifier),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Box(Modifier.width(6.dp).height(24.dp).background(Fmt.color(mode?.let { modeColor(it) } ?: WAITING), RoundedCornerShape(3.dp)))
    Column(Modifier.weight(1f)) {
        Text(title, color = if (bold) Ink else Color(0xFF4A4F55), fontSize = 14.sp, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
        if (detail.isNotEmpty()) Text(detail, color = Quiet, fontSize = 12.sp)
    }
    Text(time + if (onClick != null) "  ›" else "", color = Color(0xFF4A4F55), fontSize = 13.sp)
}

/** The recorded way there, a line for each leg in its colour. Legs whose points are gone are left out. */
internal suspend fun journeyTracks(db: AppDatabase, j: Journey): List<Pair<List<Pair<Double, Double>>, Long>> = withContext(Dispatchers.IO) {
    val points = db.points().between(j.span.startMs, j.span.endMs + 1)
    j.legs.mapNotNull { leg ->
        val within = points.filter { it.timeMs in leg.span.startMs..leg.span.endMs }
        val track = (db.trips().byIdNow(leg.tripId)?.track(within) ?: within).filter { it.accuracyM <= 50f }.map { it.lat to it.lon }
        if (track.size < 2) null else track to modeColor(leg.mode)
    }
}

/** The whole way from one place to another: on one map, with moving and waiting apart, and leg by leg. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun JourneyScreen(vm: MainViewModel, startMs: Long, onTrip: (Long, Long) -> Unit, onBack: () -> Unit) {
    val places by vm.places.collectAsState()
    val db = (LocalContext.current.applicationContext as LifeDataApp).db
    var loaded by remember { mutableStateOf(false) }
    val found by remember(startMs) { vm.journeyFrom(startMs) }.collectAsState(initial = null)
    val journey = found
    LaunchedEffect(journey) {
        if (journey?.hasLegs == true) loaded = true
        // Split until there's only one leg left: that's just a trip again, and Timeline shows it.
        else if (loaded) onBack()
    }
    var choosing by remember { mutableStateOf<List<Pair<String, Span>>?>(null) }
    val tracks by produceState(emptyList<Pair<List<Pair<Double, Double>>, Long>>(), journey) { value = journey?.let { journeyTracks(db, it) }.orEmpty() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
        if (journey == null) { Text("Working it out…", color = Quiet); return@Column }
        val zone = vm.zoneAt(journey.span.startMs); val arrived = vm.zoneAt(journey.span.endMs)
        fun clocks(s: Span) = Fmt.clock(s.startMs, vm.zoneAt(s.startMs)) + " to " + Fmt.clock(s.endMs, vm.zoneAt(s.endMs))
        Text(journeyName(journey, places), color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(DateTimeFormatter.ofPattern("EEEE d MMMM").format(vm.days.value.at(journey.span.startMs)) + " · " + clocks(journey.span) +
            (if (Fmt.placeZone(arrived.id, journey.span.endMs, zone) != null) " ${Fmt.zoneName(arrived)}" else ""), color = Quiet, fontSize = 13.sp)
        val from = places.firstOrNull { it.id == journey.fromId }; val to = places.firstOrNull { it.id == journey.toId }
        DayMap(
            route = emptyList(), routes = tracks,
            // White where you changed.
            pins = tracks.dropLast(1).map { (t, _) -> MapPin(t.last().first, t.last().second, 0xFFFFFFFF) } +
                listOfNotNull(from?.let { MapPin(it.lat, it.lon, 0xFF1E7B44) }, to?.let { MapPin(it.lat, it.lon, 0xFFB3261E, highlight = true) }),
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).height(260.dp).clip(RoundedCornerShape(16.dp)),
            fitKey = startMs,
        )
        StatGrid(listOf(
            "Door to door" to Fmt.duration(journey.span.ms), "Distance" to Fmt.distance(journey.distanceM),
            "Moving" to Fmt.duration(journey.movingMs), "Waiting" to Fmt.duration(journey.waitingMs.coerceAtLeast(0)),
        ))
        SectionLabel("Legs")
        Card {
            parts(journey).forEach { (leg, wait) ->
                if (leg != null) LegRow(leg.mode, modeName(leg.mode), Fmt.distance(leg.distanceM) + (pace(leg)?.let { " · $it" } ?: "") + "\n" + clocks(leg.span),
                    Fmt.duration(leg.span.ms), onClick = { onTrip(leg.span.startMs, leg.span.endMs) }, bold = true)
                else LegRow(null, "Waiting", listOfNotNull(places.firstOrNull { it.id == wait!!.placeId }?.name, clocks(wait!!.span)).joinToString("\n"), Fmt.duration(wait.span.ms), onClick = null, bold = true)
            }
        }
        FlowRow(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val changes = journey.legs.zipWithNext { a, b ->
                val where = journey.waits.firstOrNull { it.span.startMs >= a.span.endMs - 90_000L && it.span.endMs <= b.span.startMs + 90_000L }?.placeId?.let { id -> places.firstOrNull { it.id == id }?.name }
                "Between ${modeName(a.mode).lowercase()} and ${modeName(b.mode).lowercase()}, ${Fmt.clock(b.span.startMs, vm.zoneAt(b.span.startMs))}" + (where?.let { " at $it" } ?: "") to
                    Span(minOf(a.span.endMs, b.span.startMs), maxOf(a.span.endMs, b.span.startMs))
            }
            fun choose(from: List<Pair<String, Span>>) { if (from.size == 1) vm.io { vm.repo.markJourney(from[0].second, false) } else choosing = from }
            OutlinedButton(onClick = { choose(changes) }) { Text("Split this journey", fontSize = 13.sp) }
            val stops = journey.waits.filter { it.visitId != null }.map { w -> (places.firstOrNull { it.id == w.placeId }?.name ?: "A stop") + ", " + clocks(w.span) to w.span }
            if (stops.isNotEmpty()) OutlinedButton(onClick = { choose(stops) }) { Text("Waiting was a real stop", fontSize = 13.sp) }
        }
        Text("To put it back together, open the stop, or the last trip before the split.", Modifier.padding(top = 4.dp), color = Quiet, fontSize = 12.sp)
        Spacer(Modifier.height(24.dp))
    }
    choosing?.let { list ->
        AlertDialog(
            onDismissRequest = { choosing = null }, title = { Text("Where does one journey end and the next begin?") },
            text = { Column { list.forEach { (label, span) ->
                Text(label, Modifier.fillMaxWidth().clickable { vm.io { vm.repo.markJourney(span, false) }; choosing = null }.padding(vertical = 14.dp), color = Ink, fontSize = 15.sp)
            } } },
            confirmButton = { TextButton(onClick = { choosing = null }) { Text("Cancel") } },
        )
    }
}

/** A walk or run by its pace, anything else by its speed. */
private fun pace(l: JourneyLeg): String? {
    val km = l.distanceM / 1000; val hours = l.span.ms / 3_600_000.0
    if (km < 0.05 || hours <= 0) return null
    return if (l.mode == TravelMode.WALKING || l.mode == TravelMode.RUNNING) TripStats.pace(hours * 60 / km) + " /km" else "%.0f km/h".format(km / hours)
}

/** Numbers two to a row, in a card. */
@Composable
internal fun StatGrid(cells: List<Pair<String, String>>) = Card {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
        cells.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                pair.forEach { (k, v) ->
                    Column(Modifier.weight(1f)) {
                        Text(k, color = Quiet, fontSize = 12.sp)
                        Text(v, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}
