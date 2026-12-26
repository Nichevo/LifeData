package app.lifedata.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.LocalDays
import app.lifedata.core.MonthRecap
import app.lifedata.core.RecapPlace
import app.lifedata.data.PlaceEntity
import app.lifedata.ui.Card
import app.lifedata.ui.DayMap
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.MapPin
import app.lifedata.ui.Pdf
import app.lifedata.ui.Quiet
import app.lifedata.ui.ScreenTitle
import app.lifedata.ui.SectionLabel
import app.lifedata.ui.TotalRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy")
private fun km(m: Double) = if (m >= 10_000) "%,.0f km".format(m / 1000) else Fmt.distance(m)
private fun some(n: Int, one: String) = "$n $one" + if (n == 1) "" else "s"

/** The month's longest trip, ready to show. */
private class Longest(val title: String, val detail: String, val route: List<Pair<Double, Double>>, val color: Long)

private class Page(val recap: MonthRecap?, val longest: Longest?)

/** One month on one page. */
@Composable
fun RecapScreen(vm: MainViewModel, first: YearMonth, onPlace: (Long) -> Unit, onTrip: (Long, Long) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val entries by vm.entries.collectAsState()
    val trips by vm.trips.collectAsState()
    val counted by vm.counted.collectAsState()
    val rollups = counted.rollups
    val places by vm.places.collectAsState()
    var picked by rememberSaveable { mutableStateOf(first.toString()) }
    val month = YearMonth.parse(picked)
    var message by remember { mutableStateOf<String?>(null) }
    val byId = remember(places) { places.associateBy { it.id } }
    val page by produceState<Page?>(null, month, entries.size, trips, rollups.days, counted.working, counted.tree, places) {
        value = null
        value = withContext(Dispatchers.IO) {
            val r = MonthRecap.of(month, entries, trips, rollups, System.currentTimeMillis(), counted.entries)
            Page(r, r?.longest?.let { longest(vm, it.startMs, it.endMs, rollups.days, byId) })
        }
    }
    val earliest = remember(entries.size, rollups.days) { entries.minOfOrNull { it.startMs }?.let { YearMonth.from(rollups.days.date(it)) } }
    val name = month.format(monthFmt)
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val p = page
        if (uri != null && p?.recap != null) vm.io {
            message = runCatching { context.openToWrite(uri).use { pdf(p.recap, p.longest, byId).write(it) } }.fold({ "Saved." }, { "Couldn't save it: ${it.message ?: "that file can't be written to"}" })
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
        ScreenTitle("Monthly recap")
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { picked = month.minusMonths(1).toString(); message = null }, enabled = earliest != null && month > earliest) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Earlier") }
            Text(name + if (month == YearMonth.now(vm.zone)) ", so far" else "", Modifier.weight(1f), color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            IconButton(onClick = { picked = month.plusMonths(1).toString(); message = null }, enabled = month < YearMonth.now(vm.zone)) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Later") }
        }
        val p = page
        val r = p?.recap
        if (p == null) Text("Working it out…", Modifier.padding(vertical = 20.dp), color = Quiet)
        else if (r == null) Card { Text("Nothing was recorded in $name.", Modifier.padding(14.dp), color = Quiet, fontSize = 14.sp) }
        else {
            Card {
                Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    figures(r).forEach { (label, value) ->
                        Column(Modifier.weight(1f)) {
                            Text(label, color = Quiet, fontSize = 12.sp, maxLines = 1)
                            Text(value, color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
            }
            if (r.changes.isNotEmpty()) {
                SectionLabel("What changed since " + month.minusMonths(1).format(DateTimeFormatter.ofPattern("MMMM")))
                Card { r.changes.forEach { TotalRow(Fmt.color(it.category.colorArgb), it.category.name, Fmt.duration(it.ms), Fmt.delta(it.deltaMs), trailingColor = deltaColor(it.deltaMs)) } }
            }
            SectionLabel("Top places")
            Card {
                r.top.forEachIndexed { i, t ->
                    Row(Modifier.fillMaxWidth().clickable { onPlace(t.placeId) }.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${i + 1}. ${byId[t.placeId]?.name ?: "A place"}", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(times(t), color = Quiet, fontSize = 12.5.sp)
                        }
                        Text(Fmt.duration(t.ms), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (r.newPlaces.isNotEmpty()) {
                SectionLabel("New places")
                Card { Text(list(r.newPlaces.mapNotNull { byId[it]?.name }), Modifier.padding(horizontal = 14.dp, vertical = 10.dp), color = Ink, fontSize = 14.sp) }
            }
            p.longest?.let { l ->
                SectionLabel("Longest trip")
                Card(Modifier.clickable { r.longest?.let { onTrip(it.startMs, it.endMs) } }) {
                    if (l.route.size >= 2) DayMap(
                        route = emptyList(), routes = listOf(l.route to l.color), interactive = false, fitKey = month,
                        pins = listOf(MapPin(l.route.first().first, l.route.first().second, 0xFF1E7B44), MapPin(l.route.last().first, l.route.last().second, 0xFFB3261E)),
                        modifier = Modifier.padding(8.dp).fillMaxWidth().height(150.dp).clip(RoundedCornerShape(12.dp)),
                    )
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Text(l.title, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(l.detail, color = Quiet, fontSize = 12.5.sp)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { save.launch("lifedata-$month.pdf") }, modifier = Modifier.weight(1f)) { Text("Save as PDF") }
                OutlinedButton(onClick = { vm.io { Pdf.share(context, "lifedata-$month.pdf", pdf(r, p.longest, byId)) } }, modifier = Modifier.weight(1f)) { Text("Share") }
            }
            message?.let { Text(it, Modifier.padding(top = 6.dp), color = Ink, fontSize = 13.sp) }
            Text("Private places aren't named in the PDF.", Modifier.padding(top = 8.dp), color = Quiet, fontSize = 12.sp)
        }
        Box(Modifier.height(28.dp))
    }
}

private fun figures(r: MonthRecap) = listOf("Places" to "${r.places}", "New places" to "${r.newPlaces.size}", "Travelled" to km(r.travelledM), "On foot" to km(r.footM))
private fun times(t: RecapPlace) = if (t.days > t.visits) some(t.days, "day") else some(t.visits, "visit")
private fun list(names: List<String>, most: Int = 6) = names.take(most).joinToString(", ") + if (names.size > most) " and ${names.size - most} more" else ""

private suspend fun longest(vm: MainViewModel, startMs: Long, endMs: Long, days: LocalDays, places: Map<Long, PlaceEntity>): Longest? {
    val db = vm.repo.db
    val trip = db.trips().betweenNow(startMs, endMs).firstOrNull { it.startMs == startMs } ?: return null
    val near = db.visits().betweenNow(startMs - 1_800_000, endMs + 1_800_000)
    val from = near.filter { it.endMs <= startMs + 60_000 }.maxByOrNull { it.endMs }?.placeId; val to = near.filter { it.startMs >= endMs - 60_000 }.minByOrNull { it.startMs }?.placeId
    // Its route would show where a private place is.
    val private = listOf(from, to).any { places[it]?.isPrivate == true }
    val name = if (from != null && to != null && !private) "${places[from]?.name} to ${places[to]?.name}, " else ""
    val mode = modeOf(trip.mode)
    return Longest(
        name + km(trip.distanceM), DateTimeFormatter.ofPattern("EEEE d MMMM").format(days.at(startMs)) + ", ${Fmt.duration(endMs - startMs)} ${modeName(mode).lowercase()}",
        if (private) emptyList() else trip.track(db.points().between(startMs, endMs + 1)).filter { it.accuracyM <= 50f }.map { it.lat to it.lon }, modeColor(mode),
    )
}

/** What's in the PDF can end up with other people, so private places aren't named in it. */
private fun pdf(r: MonthRecap, longest: Longest?, places: Map<Long, PlaceEntity>) = Pdf().apply {
    fun name(id: Long) = places[id]?.let { if (it.isPrivate) "A private place" else it.name } ?: "A place"
    title(r.month.format(monthFmt), "From LifeData")
    figures(figures(r))
    if (r.changes.isNotEmpty()) {
        heading("What changed since " + r.month.minusMonths(1).format(DateTimeFormatter.ofPattern("MMMM")))
        r.changes.forEach { val ms = it.deltaMs ?: 0; row(it.category.name, "${Fmt.duration(it.ms)}, ${if (ms > 0) "up" else "down"} ${Fmt.duration(ms)}", it.category.colorArgb) }
    }
    heading("Top places")
    r.top.forEachIndexed { i, t -> row("${i + 1}. ${name(t.placeId)}, ${times(t)}", Fmt.duration(t.ms)) }
    val open = r.newPlaces.filter { places[it]?.isPrivate == false }
    if (open.isNotEmpty()) { heading("New places"); text(list(open.map(::name), 40)) }
    longest?.let { heading("Longest trip"); route(it.route, it.color); text(it.title); text(it.detail, quiet = true) }
}
