package app.lifedata.ui.screens

import app.lifedata.data.tagAway
import app.lifedata.ui.TagChips
import app.lifedata.ui.tone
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.LifeDataApp
import app.lifedata.core.Geo
import app.lifedata.core.Span
import app.lifedata.core.TravelMode
import app.lifedata.core.TripAway
import app.lifedata.core.TripInfo
import app.lifedata.core.TripsAway
import app.lifedata.data.AppDatabase
import app.lifedata.data.Derived
import app.lifedata.ui.Accent
import app.lifedata.ui.Card
import app.lifedata.ui.DayMap
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.Line
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.MapPin
import app.lifedata.ui.PhotoStrip
import app.lifedata.ui.Quiet
import app.lifedata.ui.SectionLabel
import app.lifedata.ui.photoCount
import app.lifedata.ui.rememberPhotos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val PINS = listOf(0xFF3B6FD8, 0xFFC2417F, 0xFFE07A2E, 0xFF1F9A8A, 0xFF7B5CD6, 0xFF2E9E5B, 0xFF8A6D3B)
private val DISTANCES = listOf(20, 50, 100, 200)

/** "4 to 18 October", "28 March to 2 April", with years where they're needed. */
private fun dates(from: LocalDate, to: LocalDate, year: Boolean = false): String {
    val end = DateTimeFormatter.ofPattern(if (year || from.year != to.year) "d MMMM yyyy" else "d MMMM").format(to)
    return when {
        from == to -> end
        from.year != to.year -> DateTimeFormatter.ofPattern("d MMMM yyyy").format(from) + " to " + end
        from.month != to.month -> DateTimeFormatter.ofPattern("d MMMM").format(from) + " to " + end
        else -> "${from.dayOfMonth} to $end"
    }
}

private fun km(m: Double) = if (m >= 100_000) "%,.0f km".format(m / 1000) else Fmt.distance(m)
private fun count(n: Int, one: String) = if (n == 1) "1 $one" else "%,d ${one}s".format(n)

/** Distance by how you travelled within [s], counting only the part of each trip that falls in it. */
private fun moved(trips: List<TripInfo>, s: Span): Map<TravelMode, Double> = trips.filter { it.endMs > s.startMs && it.startMs < s.endMs }.groupBy { it.mode }
    .mapValues { (_, v) -> v.sumOf { t -> t.distanceM * (minOf(t.endMs, s.endMs) - maxOf(t.startMs, s.startMs)) / (t.endMs - t.startMs).coerceAtLeast(1) } }

/** Trips away in one year, on the Year tab. */
@Composable
internal fun AwaySection(vm: MainViewModel, year: Int, onAway: (Long) -> Unit) {
    val away by vm.away.collectAsState()
    val trips by vm.trips.collectAsState()
    var choosing by remember { mutableStateOf(false) }
    val a = away ?: return
    val list = a.trips.filter { it.start.year == year || it.nightsIn(year) > 0 }
    SectionLabel("Trips away in $year")
    if (list.isNotEmpty()) {
        val countries = list.flatMap { it.countries }.toSet().size
        StatGrid(listOf(
            "Trips" to "${list.size}", "Nights away" to "${list.sumOf { it.nightsIn(year) }}", "Furthest" to km(list.maxOf { it.furthestM }),
            if (countries > 0) "Countries" to "$countries" else "Longest" to count(list.maxOf { it.nights }, "night"),
        ))
        Spacer(Modifier.height(10.dp))
        Card {
            list.forEachIndexed { i, t ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                AwayRow(t, remember(trips, t.span) { moved(trips, t.span).values.sum() }) { onAway(t.span.startMs + t.span.ms / 2) }
            }
        }
    } else Card { Text("No nights away found.", Modifier.padding(14.dp), color = Quiet, fontSize = 14.sp) }
    Row(Modifier.fillMaxWidth().clickable { choosing = true }.heightIn(min = 44.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Found by itself: any night slept ${a.km} km or more from home.", Modifier.weight(1f), color = Quiet, fontSize = 12.sp)
        Text("Change the distance", Modifier.padding(start = 8.dp), color = Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
    val hidden = a.hidden.filter { h -> LocalDate.of(year, 1, 1).let { vm.startOf(it) < h.endMs && vm.startOf(it.plusYears(1)) > h.startMs } }
    if (hidden.isNotEmpty()) TextButton(onClick = { vm.io { vm.repo.bringBackAway(hidden.map { it.id }) } }) { Text("Bring back ${count(hidden.size, "trip")} you took off this list", fontSize = 13.sp) }
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false }, title = { Text("How far from home is away?") },
        text = { Column { DISTANCES.forEach { d ->
            Text("$d km", Modifier.fillMaxWidth().clickable { vm.setAwayKm(d); choosing = false }.padding(vertical = 14.dp), color = Ink, fontSize = 16.sp, fontWeight = if (d == a.km) FontWeight.Bold else FontWeight.Normal)
        } } },
        confirmButton = { TextButton(onClick = { choosing = false }) { Text("Cancel") } },
    )
}

@Composable
private fun AwayRow(t: TripAway, distanceM: Double, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Column(Modifier.size(48.dp).background(tone(0xFFDFE7FA, 0xFF2A3A5E), RoundedCornerShape(12.dp)), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("${t.nights}", color = tone(0xFF274F9E, 0xFFB5CAFB), fontSize = 18.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
        Text(if (t.nights == 1) "night" else "nights", color = tone(0xFF274F9E, 0xFFB5CAFB), fontSize = 11.sp, lineHeight = 12.sp)
    }
    Column(Modifier.weight(1f)) {
        Text(t.name, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(if (t.ongoing) "Since " + DateTimeFormatter.ofPattern("d MMMM").format(t.start) else dates(t.start, t.end), color = Quiet, fontSize = 12.5.sp)
        val towns = t.slept.map { it.label }.distinct()
        val where = when {
            t.countries.isNotEmpty() && towns.isNotEmpty() -> towns.take(3).joinToString(", ") + (if (towns.size > 3) " and ${towns.size - 3} more" else "") + " · " + count(t.placeIds.size, "place")
            towns.size > 1 -> count(towns.size, "town")
            else -> count(t.placeIds.size, "place")
        }
        Text(where + if (t.countries.isEmpty() && distanceM >= 1000) " · " + km(distanceM) else "", color = Quiet, fontSize = 12.5.sp)
    }
    Text("›", color = Quiet, fontSize = 18.sp)
}

/** One trip away: where you slept, how you got around, your photos and notes, and each day. [moment] is any time during it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AwayScreen(vm: MainViewModel, moment: Long, onDay: (LocalDate) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val db = remember { (context.applicationContext as LifeDataApp).db }
    // Moves along when you change the dates, or the trip you're looking at could fall outside them.
    var at by rememberSaveable(moment) { mutableLongStateOf(moment) }
    val away by vm.away.collectAsState()
    val allTrips by vm.trips.collectAsState()
    val entries by vm.entries.collectAsState()
    val places by vm.places.collectAsState()
    val tree by vm.tree.collectAsState()
    val notes by vm.notes.collectAsState()
    var renaming by remember { mutableStateOf(false) }
    var dating by remember { mutableStateOf(false) }

    val a = away
    val trip = a?.trips?.firstOrNull { at >= it.span.startMs && at < it.span.endMs }
    if (a == null || trip == null) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            Back(onBack)
            Text(if (a == null) "Working it out…" else "This is no longer a trip away.", color = Quiet)
        }
        return
    }
    val span = trip.span
    // The visit you're in grows every minute, which isn't worth working the days out again for.
    val byDay by produceState<List<Pair<LocalDate, String?>>?>(null, span, entries.size, allTrips, places) {
        value = withContext(Dispatchers.Default) {
            val known = Derived.awayPlaces(places, tree).associateBy { it.id }
            generateSequence(trip.start) { it.plusDays(1) }.takeWhile { it <= trip.end }.map { d ->
                d to TripsAway.dayLine(maxOf(vm.startOf(d), span.startMs), minOf(vm.startOf(d.plusDays(1)), span.endMs), entries, allTrips, known)
            }.toList()
        }
    }
    val routes by produceState(emptyList<Pair<List<Pair<Double, Double>>, Long>>(), trip.start, trip.end, allTrips.size) { value = awayRoutes(db, trip) }
    val (photos, askPhotos) = rememberPhotos(span.startMs, if (trip.ongoing) Long.MAX_VALUE else span.endMs, PHOTOS)
    val taken by produceState(0, photos) { value = withContext(Dispatchers.IO) { photoCount(context, span.startMs, span.endMs) } }
    val towns = trip.slept.distinctBy { it.label }
    fun color(label: String) = PINS[towns.indexOfFirst { it.label == label }.coerceAtLeast(0) % PINS.size]

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        item {
            Back(onBack)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(trip.name, Modifier.weight(1f, fill = false), color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = { renaming = true }) { Text("Rename") }
            }
            Text((if (trip.ongoing) "Since " + DateTimeFormatter.ofPattern("d MMMM yyyy").format(trip.start) else dates(trip.start, trip.end, year = true)) + " · " + count(trip.nights, "night") + if (trip.ongoing) " so far" else "",
                color = Quiet, fontSize = 13.sp)
            TagChips(vm, trip.edit?.tags.orEmpty(), modifier = Modifier.padding(top = 8.dp)) { id, add -> vm.repo.tagAway(trip, id, add) }
            DayMap(
                route = emptyList(), routes = routes,
                pins = towns.map { MapPin(it.lat, it.lon, color(it.label), label = it.label) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).height(260.dp).clip(RoundedCornerShape(16.dp)),
                fitKey = trip.start,
            )
            val by = remember(allTrips, span) { moved(allTrips, span) }
            val flights = allTrips.count { it.mode == TravelMode.FLYING && it.startMs >= span.startMs && it.startMs < span.endMs }
            val foot = (by[TravelMode.WALKING] ?: 0.0) + (by[TravelMode.RUNNING] ?: 0.0)
            val rides = by.filterKeys { it !in setOf(TravelMode.WALKING, TravelMode.RUNNING, TravelMode.FLYING, TravelMode.UNKNOWN) }.toList().sortedByDescending { it.second }.filter { it.second >= 1000 }
            StatGrid(buildList {
                add("Places" to "%,d".format(trip.placeIds.size))
                add("On foot" to km(foot))
                rides.take(if (flights > 0) 1 else 2).forEach { (m, d) -> add((if (m == TravelMode.TRAIN || m == TravelMode.BUS || m == TravelMode.BOAT) "By ${modeName(m).lowercase()}" else modeName(m)) to km(d)) }
                if (flights > 0) add("Flying" to count(flights, "flight"))
            })
        }
        if (trip.slept.isNotEmpty()) item {
            SectionLabel("Where you slept")
            Card {
                trip.slept.forEach { s -> SleptRow(color(s.label), s.label, dates(s.from, s.to), s.nights) }
                val unknown = trip.nights - trip.slept.sumOf { it.nights }
                if (unknown > 0) SleptRow(0xFFD9DADC, "Travelling, or not recorded", "", unknown)
            }
        }
        item {
            if (askPhotos != null) TextButton(onClick = askPhotos, modifier = Modifier.padding(top = 8.dp)) { Text("Show photos I took on this trip") }
            else photos?.takeIf { it.isNotEmpty() }?.let {
                SectionLabel("Photos (${"%,d".format(maxOf(taken, it.size))})")
                PhotoStrip(it, height = 110)
                if (taken > it.size) Text("${it.size} of them, from across the trip.", color = Quiet, fontSize = 12.sp)
            }
        }
        val written = notes.filter { it.endMs > span.startMs && it.startMs < span.endMs }.sortedBy { it.startMs }
        if (written.isNotEmpty()) {
            item { SectionLabel("Your notes (${written.size})") }
            items(written, key = { "note${it.id}" }) { v ->
                Card(Modifier.padding(bottom = 6.dp).clickable { onDay(vm.days.value.date(v.startMs)) }) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                        Text("“${v.note}”", color = Ink, fontSize = 14.sp)
                        Text((places.firstOrNull { it.id == v.placeId }?.name ?: "A place") + " · " + DateTimeFormatter.ofPattern("EEE d MMMM").format(vm.days.value.date(v.startMs)), color = Quiet, fontSize = 12.sp)
                    }
                }
            }
        }
        item {
            SectionLabel("Day by day")
            Card {
                byDay.orEmpty().forEachIndexed { i, (d, line) ->
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                    Row(Modifier.fillMaxWidth().clickable { onDay(d) }.heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(DateTimeFormatter.ofPattern("EEE d MMMM").format(d), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(line ?: "Nothing recorded", color = Quiet, fontSize = 12.5.sp)
                        }
                        Text("›", color = Quiet, fontSize = 18.sp)
                    }
                }
            }
            Row(Modifier.padding(top = 10.dp, bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.io { vm.repo.hideAway(trip) }; onBack() }) { Text("Not a trip away", fontSize = 13.sp) }
                OutlinedButton(onClick = { dating = true }) { Text("Change the dates", fontSize = 13.sp) }
            }
        }
    }

    if (renaming) {
        var name by remember { mutableStateOf(trip.name) }
        AlertDialog(
            onDismissRequest = { renaming = false }, title = { Text("Name this trip") },
            text = { Column {
                OutlinedTextField(name, { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (trip.edit?.name != null) Text("Leave it empty to go back to the name LifeData gave it.", Modifier.padding(top = 6.dp), color = Quiet, fontSize = 12.sp)
            } },
            // The name it came with, saved as yours, would no longer follow where you slept.
            confirmButton = { TextButton(onClick = { if (name.trim() != trip.name) vm.io { vm.repo.renameAway(trip, name) }; renaming = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
    if (dating) {
        // The date picker works in UTC midnight millis.
        fun utc(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        fun local(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
        val today = utc(LocalDate.now(vm.zone))
        val state = rememberDateRangePickerState(utc(trip.start), utc(trip.end), selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= today
        })
        val from = state.selectedStartDateMillis; val to = state.selectedEndDateMillis
        DatePickerDialog(
            onDismissRequest = { dating = false },
            confirmButton = { TextButton(enabled = from != null && to != null && to > from, onClick = {
                if (from != null && to != null) {
                    val s = a.finder.between(local(from), local(to))
                    at = s.startMs + s.ms / 2
                    vm.io { vm.repo.setAwayDates(trip, s) }
                }
                dating = false
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { dating = false }) { Text("Cancel") } },
        ) { DateRangePicker(state, Modifier.height(460.dp), title = { Text("Left home, and back home", Modifier.padding(start = 24.dp, top = 16.dp)) }) }
    }
}

private const val PHOTOS = 48

@Composable
private fun Back(onBack: () -> Unit) = TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }

@Composable
private fun SleptRow(color: Long, label: String, dates: String, nights: Int) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Box(Modifier.width(6.dp).height(34.dp).background(Fmt.color(color), RoundedCornerShape(3.dp)))
    Column(Modifier.weight(1f)) {
        Text(label, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (dates.isNotEmpty()) Text(dates, color = Quiet, fontSize = 12.5.sp)
    }
    Text(count(nights, "night"), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
}

private const val TRACK_POINTS = 80
private const val NEAR_STAY_M = 150_000.0
/** A visit this close in time to a trip is where it began or ended. */
private const val SEAM_MS = 30 * 60_000L

/** The way you went, thinned out. Where no track was kept, a straight line between the places either side. */
private suspend fun awayRoutes(db: AppDatabase, trip: TripAway): List<Pair<List<Pair<Double, Double>>, Long>> = withContext(Dispatchers.IO) {
    val s = trip.span
    val places = db.places().allNow().associateBy { it.id }
    val visits = db.visits().betweenNow(s.startMs - 86_400_000L, s.endMs + 86_400_000L)
    val ends = visits.sortedBy { it.endMs }
    fun where(placeId: Long?) = places[placeId]?.let { it.lat to it.lon }
    val trips = db.trips().betweenNow(s.startMs, s.endMs)
    val flew = trips.any { it.mode == TravelMode.FLYING.name }
    trips.mapNotNull { t ->
        val track = t.track(db.points().between(t.startMs, t.endMs + 1)).filter { it.accuracyM <= 100f }.map { it.lat to it.lon }
        val line = if (track.size >= 2) track.filterIndexed { i, _ -> i % (track.size / TRACK_POINTS + 1) == 0 || i == track.lastIndex }
            else listOfNotNull(where(ends.lastOrNull { it.endMs <= t.startMs + SEAM_MS }?.takeIf { it.endMs >= t.startMs - SEAM_MS }?.placeId),
                where(visits.firstOrNull { it.startMs >= t.endMs - SEAM_MS }?.takeIf { it.startMs <= t.endMs + SEAM_MS }?.placeId))
        // The flights there and back, and the way to the airport, would shrink the trip itself to a dot.
        val within = !flew || listOf(line.firstOrNull(), line.lastOrNull()).all { p -> p != null && trip.slept.any { Geo.distanceM(it.lat, it.lon, p.first, p.second) <= NEAR_STAY_M } }
        if (line.size < 2 || !within) null else line to modeColor(modeOf(t.mode))
    }
}
