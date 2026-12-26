package app.lifedata.ui.screens

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.data.tagTrip
import app.lifedata.core.TagIds
import app.lifedata.ui.TagChips
import app.lifedata.LifeDataApp
import app.lifedata.core.ChartPoint
import app.lifedata.core.Pauses
import app.lifedata.core.TrackPoint
import app.lifedata.core.TripStats
import app.lifedata.core.TripStatsResult
import app.lifedata.data.routeOffer
import app.lifedata.processing.DayProcessor
import app.lifedata.processing.Elevation
import app.lifedata.ui.Card
import app.lifedata.ui.DayMap
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.Line
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.MapPin
import app.lifedata.ui.Quiet
import app.lifedata.ui.SectionLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val Teal: Color get() = Fmt.color(0xFF1F9A8A)
private val Earth: Color get() = Fmt.color(0xFF8A6D3B)

/** One trip in detail: the route, distance, time, speed or pace, climb, charts and km splits. */
@Composable
fun TripScreen(vm: MainViewModel, startMs: Long, routeEndMs: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val db = remember { (context.applicationContext as LifeDataApp).db }
    val places by vm.places.collectAsState()
    val trip by remember(startMs) { db.trips().starting(startMs) }.collectAsState(initial = null)
    // The trip can grow when you join it to the next one, so follow its saved end time.
    val endMs = trip?.endMs ?: routeEndMs
    var stats by remember { mutableStateOf<TripStatsResult?>(null) }
    var nextTrip by remember { mutableStateOf<app.lifedata.data.TripEntity?>(null) }
    var joinMsg by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(endMs) {
        // Only offer to join across a short stop; longer gaps are real visits.
        nextTrip = withContext(Dispatchers.IO) { db.trips().betweenNow(endMs, endMs + DayProcessor.JOIN_GAP_MS).firstOrNull { it.startMs >= endMs } }
    }
    // The clocks where you left from and where you got to, when they differ from this phone's.
    var zones by remember { mutableStateOf<Pair<java.time.ZoneId?, java.time.ZoneId?>>(null to null) }
    LaunchedEffect(startMs, endMs) {
        zones = withContext(Dispatchers.IO) {
            val near = db.visits().betweenNow(startMs - 15 * 60_000L, endMs + 15 * 60_000L)
            suspend fun zone(v: app.lifedata.data.VisitEntity?, at: Long) = v?.let { db.places().byIdNow(it.placeId)?.zone }?.let { Fmt.placeZone(it, at, vm.zone) }
            zone(near.lastOrNull { it.endMs <= startMs + 60_000L }, startMs) to zone(near.firstOrNull { it.startMs >= endMs - 60_000L }, endMs)
        }
    }
    var elevationSource by remember { mutableStateOf("") }
    var fixes by remember { mutableStateOf<List<app.lifedata.data.PointEntity>>(emptyList()) }

    val source = trip?.source
    LaunchedEffect(startMs, endMs, source) {
        stats = withContext(Dispatchers.IO) {
            val all = db.points().between(startMs, endMs + 1)
            val raw = trip?.track(all) ?: all
            withContext(Dispatchers.Main) { fixes = raw.filter { it.accuracyM <= 50f } }
            val good = raw.filter { it.accuracyM <= 50f }.ifEmpty { raw }
            suspend fun calc(pts: List<app.lifedata.data.PointEntity>): TripStatsResult {
                val heights = TripStats.heights(pts.map { it.demM?.toDouble() }, pts.map { it.altitudeM?.toDouble() })
                withContext(Dispatchers.Main) { elevationSource = if (heights.fromTerrain) "terrain map" else "GPS" }
                return TripStats.of(pts.mapIndexed { i, it -> TrackPoint(it.timeMs, it.lat, it.lon, it.accuracyM, it.speedMps, heights.values[i]) }, startMs, endMs)
            }
            // Show what we have straight away, then add terrain heights when they arrive.
            val first = calc(good)
            withContext(Dispatchers.Main) { stats = first }
            calc(Elevation.fill(db, good))
        }
    }

    val mode = modeOf(trip?.mode ?: "UNKNOWN")
    var choosing by remember { mutableStateOf(false) }
    // Whether to call every trip on this route what you've just called this one.
    var offer by remember { mutableStateOf<app.lifedata.data.RouteOffer?>(null) }
    val onFoot = mode == app.lifedata.core.TravelMode.WALKING || mode == app.lifedata.core.TravelMode.RUNNING
    val s = stats
    val dayFmt = DateTimeFormatter.ofPattern("EEEE d MMMM")
    // For a car trip the mileage app measured, its own distance is the one to show.
    val distanceM = trip?.takeIf { it.source == app.lifedata.data.TripEntity.MILEAGE && it.distanceM > 0 }?.distanceM ?: s?.distanceM
    val tripMessage by vm.tripMessage.collectAsState()
    androidx.compose.runtime.DisposableEffect(startMs) { onDispose { vm.tripMessage.value = null } }

    // Photos taken on the trip, placed on the route where you were when you took them.
    val (photos, askPhotos) = app.lifedata.ui.rememberPhotos(startMs, endMs)
    var viewing by remember { mutableStateOf<Int?>(null) }
    val mapPhotos = remember(photos, fixes) {
        photos.orEmpty().mapNotNull { p -> p.thumb?.let { t -> whereAt(fixes, p.takenMs)?.let { (la, lo) -> app.lifedata.ui.MapPhoto(la, lo, app.lifedata.ui.mapBadge(t)) } } }
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        item {
            TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
            Text(modeName(mode) + (distanceM?.let { ", " + Fmt.distance(it) } ?: ""), color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            val leftIn = zones.first ?: vm.zone; val arrivedIn = zones.second ?: vm.zone
            val clocks = if (leftIn == arrivedIn) "${Fmt.clock(startMs, leftIn)} to ${Fmt.clock(endMs, leftIn)}" + (if (leftIn == vm.zone) "" else ", " + Fmt.zoneName(leftIn))
                else "${Fmt.clock(startMs, leftIn)} ${Fmt.zoneName(leftIn)} to ${Fmt.clock(endMs, arrivedIn)} ${Fmt.zoneName(arrivedIn)}"
            Text("${dayFmt.format(Instant.ofEpochMilli(startMs).atZone(leftIn))} · $clocks", color = Quiet, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            val route = s?.route.orEmpty()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(10.dp).height(10.dp).background(Fmt.color(modeColor(mode)), RoundedCornerShape(3.dp)))
                Text("  ${modeName(mode)}${when (trip?.source) { "manual" -> " (set by you)"; "mileagelog" -> " (from your mileage app)"; else -> "" }}", color = Ink, fontSize = 14.sp, modifier = Modifier.weight(1f))
                androidx.compose.material3.OutlinedButton(onClick = { choosing = true }, enabled = trip != null) { Text("Wrong? Change") }
            }
            trip?.let { t -> TagChips(vm, TagIds.decode(t.tags), modifier = Modifier.padding(top = 6.dp)) { id, add -> vm.repo.tagTrip(t, id, add) } }
            offer?.let { o -> RouteOfferCard(vm, o, places) { offer = null } }
            nextTrip?.takeIf { it.source != "mileagelog" && trip?.source != "mileagelog" }?.let { nt ->
                val gap = nt.startMs - endMs
                androidx.compose.material3.OutlinedButton(
                    onClick = { trip?.let { t -> vm.io { vm.repo.joinTrips(t, nt) }; joinMsg = "Joined. The stop is now a pause in this trip." } },
                    enabled = trip != null, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                ) { Text("Join with the next trip (${modeName(modeOf(nt.mode)).lowercase()}, ${if (gap < 60_000L) "straight after" else "after a ${Fmt.duration(gap)} stop"})") }
            }
            nextTrip?.let { nt ->
                val between = app.lifedata.core.Span(endMs, nt.startMs)
                val split by remember(between) { vm.splitAt(between) }.collectAsState(initial = false)
                if (split) TextButton(onClick = { vm.io { vm.repo.markJourney(between, true) } }) { Text("Split from the ${modeName(modeOf(nt.mode)).lowercase()} after it. Make them one journey again") }
            }
            joinMsg?.let { Text(it, color = Quiet, fontSize = 12.sp) }
            // What you'd written at the stops this trip was joined across.
            Pauses.decode(trip?.pauses).filter { it.note != null }.forEach { p ->
                Text("Pause at ${places.firstOrNull { it.id == p.placeId }?.name ?: "a stop"}, ${Fmt.clock(p.startMs, leftIn)}: “${p.note}”", Modifier.padding(top = 6.dp), color = Ink, fontSize = 13.sp)
            }
            if (trip?.source == "manual") {
                TextButton(onClick = { trip?.let { t -> vm.undoTrip(t, onBack) } }) { Text("Undo my changes (join or type) and re-detect this trip") }
                tripMessage?.let { Text(it, color = Ink, fontSize = 13.sp) }
            }
            Spacer(Modifier.height(8.dp))
            DayMap(
                route = emptyList(),
                routes = listOf(route to modeColor(mode)),
                photos = mapPhotos,
                onPhotoTap = { viewing = it },
                pins = listOfNotNull(route.firstOrNull()?.let { MapPin(it.first, it.second, 0xFF1E7B44) }, route.lastOrNull()?.let { MapPin(it.first, it.second, 0xFFB3261E, highlight = true) }),
                modifier = Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(16.dp)),
                fitKey = startMs,
            )
            Spacer(Modifier.height(12.dp))
        }
        item {
            if (askPhotos != null) TextButton(onClick = askPhotos) { Text("Show photos I took on this trip") }
            else photos?.takeIf { it.isNotEmpty() }?.let { list ->
                Text("Photos (${list.size}) · tap one, or a photo on the map", color = Quiet, fontSize = 12.sp)
                app.lifedata.ui.PhotoStrip(list, height = 170)
                Spacer(Modifier.height(8.dp))
            }
        }
        if (s == null) { item { Text("Working it out…", color = Quiet) }; return@LazyColumn }
        item {
            Panel {
                val cells = buildList {
                    add("Distance" to Fmt.distance(distanceM ?: s.distanceM))
                    add("Time" to Fmt.duration(s.durationMs))
                    add("Moving time" to Fmt.duration(s.movingMs))
                    if (onFoot && s.paceMinPerKm != null) add("Pace" to "${TripStats.pace(s.paceMinPerKm!!)} /km")
                    add("Average speed" to "%.1f km/h".format(s.movingSpeedKmh))
                    add("Top speed" to "%.1f km/h".format(s.maxSpeedKmh))
                    s.gainM?.let { add("Climb" to "↑ %.0f m  ↓ %.0f m".format(it, s.lossM ?: 0.0)) }
                    if (s.minElevM != null && s.maxElevM != null) add("Height" to "%.0f–%.0f m".format(s.minElevM, s.maxElevM))
                }
                cells.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        pair.forEach { (k, v) ->
                            Column(Modifier.weight(1f)) {
                                Text(k, color = Quiet, fontSize = 12.sp)
                                Text(v, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (s.distanceM < 50) Text("Not enough GPS points were saved for this trip to say much.", color = Quiet, fontSize = 12.sp)
            }
            Spacer(Modifier.height(12.dp))
        }
        trip?.extJson?.let { ext -> runCatching { app.lifedata.core.MileageLog.parseTrip(ext) }.getOrNull() }?.let { m ->
            item {
                Panel {
                    SectionLabel("From your mileage app")
                    val rows = buildList {
                        m.title?.let { add("Trip" to it) }
                        m.vehicle?.let { add("Vehicle" to it) }
                        if (m.stops.isNotEmpty()) add("Stops" to m.stops.joinToString(", ") { st -> (st.name ?: "stop") + " " + Fmt.duration(st.departMs - st.arriveMs) })
                        m.trafficLights?.let { add("Traffic lights" to "$it passed, stopped at ${m.stoppedAtLights ?: 0}" + (m.waitAtLightsS?.let { w -> ", waited ${Fmt.duration(w * 1000)}" } ?: "")) }
                        m.weather?.let { add("Weather" to it + (m.tempC?.let { t -> ", %.0f°C".format(t) } ?: "")) }
                        if (m.expenses.isNotEmpty()) add("Costs" to m.expenses.joinToString(", ") { (d, a) -> d + " $" + "%.2f".format(a) })
                        m.notes?.let { add("Notes" to it) }
                    }
                    rows.forEach { (k, v) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(k, Modifier.width(110.dp), color = Quiet, fontSize = 13.sp)
                            Text(v, Modifier.weight(1f), color = Ink, fontSize = 14.sp)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
        if (s.elevation.size >= 2) item {
            Panel {
                SectionLabel("Elevation")
                LineChart(s.elevation, Earth, filled = true, unit = "m")
                if (elevationSource.isNotEmpty()) Text("Heights from the $elevationSource", color = Quiet, fontSize = 11.sp)
            }
            Spacer(Modifier.height(12.dp))
        }
        if (s.speed.size >= 2) item {
            Panel {
                SectionLabel(if (onFoot) "Speed (km/h)" else "Speed")
                LineChart(s.speed, Teal, filled = false, unit = "km/h")
            }
            Spacer(Modifier.height(12.dp))
        }
        if (s.splits.isNotEmpty() && s.distanceM >= 1000) item {
            Panel {
                SectionLabel("Splits")
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text("km", Modifier.width(44.dp), color = Quiet, fontSize = 12.sp)
                    Text(if (onFoot) "Pace" else "Speed", Modifier.weight(1f), color = Quiet, fontSize = 12.sp)
                    Text("Height", Modifier.width(64.dp), color = Quiet, fontSize = 12.sp)
                }
                val best = s.splits.filter { it.partialKm >= 0.99 }.minOfOrNull { it.ms }
                s.splits.forEach { sp ->
                    val minPerKm = sp.ms / 60_000.0 / sp.partialKm
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (sp.partialKm < 0.99) "%.1f".format(sp.km - 1 + sp.partialKm) else "${sp.km}", Modifier.width(44.dp), color = Ink, fontSize = 14.sp)
                        Text(
                            if (onFoot) TripStats.pace(minPerKm) + " /km" else "%.1f km/h".format(60 / minPerKm),
                            Modifier.weight(1f), color = Ink, fontSize = 14.sp,
                            fontWeight = if (sp.ms == best) FontWeight.Bold else FontWeight.Normal,
                        )
                        Text((if (sp.elevChangeM >= 0) "+" else "−") + "%.0f m".format(abs(sp.elevChangeM)), Modifier.width(64.dp), color = Quiet, fontSize = 13.sp)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    viewing?.let { i -> photos?.let { app.lifedata.ui.PhotoViewer(it, i) { viewing = null } } }
    if (choosing) trip?.let { t ->
        ModePicker(mode, onPick = { m ->
            choosing = false; offer = null
            vm.io { vm.repo.setTripMode(t, m); offer = vm.repo.routeOffer(t, mode, m) }
        }, onDismiss = { choosing = false })
    }
}

/** A card with room inside, so nothing touches the rounded edge. */
@Composable
private fun Panel(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) =
    Card { Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), content = content) }

@Composable
internal fun ModePicker(current: app.lifedata.core.TravelMode, onPick: (app.lifedata.core.TravelMode) -> Unit, onDismiss: () -> Unit) {
    val options = listOf(
        app.lifedata.core.TravelMode.WALKING, app.lifedata.core.TravelMode.RUNNING, app.lifedata.core.TravelMode.CYCLING,
        app.lifedata.core.TravelMode.DRIVING, app.lifedata.core.TravelMode.BUS, app.lifedata.core.TravelMode.TRAIN,
        app.lifedata.core.TravelMode.BOAT, app.lifedata.core.TravelMode.FLYING,
    )
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("How did you travel?") },
        text = {
            Column {
                options.forEach { m ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(m) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.width(12.dp).height(12.dp).background(Fmt.color(modeColor(m)), RoundedCornerShape(3.dp)))
                        Text("  " + modeName(m), color = Ink, fontSize = 16.sp, fontWeight = if (m == current) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A simple line (or filled area) chart against distance, with min and max labels. */
@Composable
private fun LineChart(points: List<ChartPoint>, color: Color, filled: Boolean, unit: String) {
    val minV = points.minOf { it.value }; val maxV = points.maxOf { it.value }
    val maxKm = points.maxOf { it.km }.coerceAtLeast(0.001)
    val lo = if (filled) minV - (maxV - minV).coerceAtLeast(10.0) * 0.15 else 0.0
    val hi = maxV + (maxV - lo).coerceAtLeast(1.0) * 0.08
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("max %.0f $unit".format(maxV), color = Quiet, fontSize = 11.sp)
        Text("min %.0f $unit".format(minV), color = Quiet, fontSize = 11.sp)
    }
    Canvas(Modifier.fillMaxWidth().height(120.dp).padding(vertical = 4.dp)) {
        fun x(km: Double) = (km / maxKm * size.width).toFloat()
        fun y(v: Double) = (size.height - (v - lo) / (hi - lo) * size.height).toFloat()
        val line = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(x(p.km), y(p.value)) else lineTo(x(p.km), y(p.value)) } }
        if (filled) {
            val area = Path().apply { addPath(line); lineTo(x(points.last().km), size.height); lineTo(x(points.first().km), size.height); close() }
            drawPath(area, color.copy(alpha = 0.18f))
        }
        drawPath(line, color, style = Stroke(width = 2.dp.toPx()))
        drawLine(Line, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("0 km", color = Quiet, fontSize = 11.sp)
        Text("%.1f km".format(maxKm), color = Quiet, fontSize = 11.sp)
    }
}


/** Where you were at [t], from the nearest fixes either side (null if no fix within 5 minutes). */
private fun whereAt(fixes: List<app.lifedata.data.PointEntity>, t: Long): Pair<Double, Double>? {
    if (fixes.isEmpty()) return null
    val after = fixes.indexOfFirst { it.timeMs >= t }
    val a = if (after <= 0) null else fixes[after - 1]
    val b = if (after < 0) null else fixes[after]
    return when {
        a != null && b != null -> {
            val f = if (b.timeMs == a.timeMs) 0.0 else (t - a.timeMs).toDouble() / (b.timeMs - a.timeMs)
            (a.lat + (b.lat - a.lat) * f) to (a.lon + (b.lon - a.lon) * f)
        }
        else -> (a ?: b)!!.takeIf { kotlin.math.abs(it.timeMs - t) <= 5 * 60_000L }?.let { it.lat to it.lon }
    }
}
