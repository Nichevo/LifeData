package app.lifedata.ui.screens

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.CategoryTree
import app.lifedata.core.HomeWork
import app.lifedata.core.LocalDays
import app.lifedata.core.Period
import app.lifedata.core.PeriodRange
import app.lifedata.core.SiteBreakdown
import app.lifedata.core.Span
import app.lifedata.core.Timesheet
import app.lifedata.core.TimesheetDay
import app.lifedata.core.TrackPoint
import app.lifedata.core.Zone
import app.lifedata.core.words
import app.lifedata.data.PlaceEntity
import app.lifedata.data.VisitEntity
import app.lifedata.ui.Card
import app.lifedata.ui.Dot
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.Line
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Pdf
import app.lifedata.ui.Quiet
import app.lifedata.ui.ScreenTitle
import app.lifedata.ui.SectionLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private val dayFmt = DateTimeFormatter.ofPattern("EEE d")
private val clockFmt = DateTimeFormatter.ofPattern("h:mm")
private const val ESTIMATE = "a close estimate, because indoor location is only good to 20 to 40 m"

/** What each day's fixes say about being at the desk. Worked out once, however the figures are then rounded. */
private class Stays(val key: Any, val list: List<Timesheet.Stay>, val now: Long?)

/** In, out, desk and away for each day at a place, usually work. */
@Composable
fun TimesheetScreen(vm: MainViewModel, placeId: Long, onZone: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("timesheet", Context.MODE_PRIVATE) }
    val places by vm.places.collectAsState()
    val place = places.firstOrNull { it.id == placeId } ?: return
    val visits by vm.visitsForPlace(placeId).collectAsState(initial = emptyList())
    val days by vm.days.collectAsState()
    val rollups by vm.rollups.collectAsState()
    val today = LocalDate.now(vm.zone)
    var span by rememberSaveable { mutableIntStateOf(0) } // week, fortnight, month
    var at by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    var leaveOut by remember { mutableStateOf(prefs.getBoolean("leaveOut", true)) }
    var step by remember { mutableIntStateOf(prefs.getInt("step", 1)) }
    var message by remember { mutableStateOf<String?>(null) }

    val tree by vm.tree.collectAsState()
    val counted by vm.counted.collectAsState()
    val home = remember(counted) { HomeWork.byDay(counted.entries, counted.rollups.days) }
    // At work it's part of the same job. Another place with a border can have it added.
    var withHome by remember(place.categoryId) { mutableStateOf(prefs.getBoolean("home-$placeId", place.categoryId?.let { tree.isWithin(it, CategoryTree.WORK_ID) } == true)) }

    val zones = SiteBreakdown.decode(place.zones)
    var zoneName by rememberSaveable { mutableStateOf<String?>(null) }
    val desk = zones.firstOrNull { it.name == zoneName } ?: zones.firstOrNull { it.name.contains("desk", ignoreCase = true) } ?: zones.firstOrNull()

    val period = if (span == 2) Period.MONTH else Period.WEEK
    val range = rollups.rangeContaining(LocalDate.ofEpochDay(at), period).let { if (span == 1) PeriodRange(it.start.minusWeeks(1), it.endExclusive) else it }
    val key = listOf(range, desk, visits.size, visits.firstOrNull()?.endMs)
    val stays by produceState<Stays?>(null, key) {
        value = withContext(Dispatchers.IO) { load(vm, visits, range, days, desk, key) }
    }
    val shown = stays?.takeIf { it.key == key }
    val rows = remember(shown, leaveOut, step, home, withHome) {
        shown?.let { s ->
            val site = Timesheet.of(s.list, range, days, leaveOut, step, s.now)
            if (withHome) Timesheet.withHome(site, home, range, days, step, counted.entries.maxOfOrNull { it.endMs }?.takeIf { System.currentTimeMillis() - it < 120_000 }) else site
        }
    }
    val sheet = rows?.let { Sheet(place, range, it, desk?.name, leaveOut, step) }

    fun save(uri: Uri?, write: (java.io.OutputStream) -> Unit) {
        uri ?: return
        vm.io { message = runCatching { context.openToWrite(uri).use(write) }.fold({ "Saved." }, { "Couldn't save it: ${it.message ?: "that file can't be written to"}" }) }
    }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { u -> sheet?.let { s -> save(u) { it.write(Timesheet.csv(s.rows, s.desk).toByteArray()) } } }
    val pdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { u -> sheet?.let { s -> save(u) { s.pdf().write(it) } } }
    val fileName = "timesheet-${range.start}-to-${range.endExclusive.minusDays(1)}"

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
        ScreenTitle("${place.name} timesheet")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf("Week", "Fortnight", "Month").forEachIndexed { i, l -> SegmentedButton(span == i, { span = i }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(l) } }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            // A fortnight moves a week at a time, so that it can line up with yours.
            IconButton(onClick = { at = rollups.step(LocalDate.ofEpochDay(at), period, -1).toEpochDay() }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Earlier") }
            Text(range.words(), Modifier.weight(1f), color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            IconButton(onClick = { at = rollups.step(LocalDate.ofEpochDay(at), period, 1).toEpochDay() }, enabled = range.endExclusive <= today) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Later") }
        }
        if (sheet == null) Text("Working it out…", Modifier.padding(vertical = 20.dp), color = Quiet)
        else if (sheet.rows.isEmpty()) Card { Text("You weren't recorded at ${place.name} in this time.", Modifier.padding(14.dp), color = Quiet, fontSize = 14.sp) }
        else SheetView(sheet)

        if (zones.size > 1) {
            SectionLabel("Which zone is your desk")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { zones.forEach { z -> FilterChip(z == desk, { zoneName = z.name }, { Text(z.name) }) } }
        }
        SectionLabel("What counts")
        Card {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Leave out time off site", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text("Such as lunch in town", color = Quiet, fontSize = 12.5.sp)
                }
                Switch(leaveOut, { leaveOut = it; prefs.edit().putBoolean("leaveOut", it).apply() })
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Round to 15 minutes", Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Switch(step == 15, { step = if (it) 15 else 1; prefs.edit().putInt("step", step).apply() })
            }
            if (home.isNotEmpty()) Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Include work from home", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text("${Fmt.duration(home.filterKeys { it >= range.start && it < range.endExclusive }.values.sumOf { v -> v.sumOf { it.ms } })} in this time", color = Quiet, fontSize = 12.5.sp)
                }
                Switch(withHome, { withHome = it; prefs.edit().putBoolean("home-$placeId", it).apply() })
            }
        }
        val ready = sheet != null && sheet.rows.isNotEmpty()
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { csv.launch("$fileName.csv") }, enabled = ready, modifier = Modifier.weight(1f)) { Text("Export CSV") }
            OutlinedButton(onClick = { pdf.launch("$fileName.pdf") }, enabled = ready, modifier = Modifier.weight(1f)) { Text("Export PDF") }
        }
        message?.let { Text(it, Modifier.padding(top = 6.dp), color = Ink, fontSize = 13.sp) }
        if (desk == null) {
            Text(if (place.area == null) "To split each day into desk and away, draw a border around this place first, then a zone for your desk." else "Draw a zone around your desk to split each day into desk and away.",
                Modifier.padding(top = 10.dp), color = Quiet, fontSize = 12.sp)
            if (place.area != null) TextButton(onClick = onZone) { Text("Draw a zone") }
        } else Text("Uses the border and the ${desk.name} zone you've drawn. Desk time is $ESTIMATE.", Modifier.padding(top = 10.dp), color = Quiet, fontSize = 12.sp)
        Box(Modifier.height(28.dp))
    }
}

private suspend fun load(vm: MainViewModel, visits: List<VisitEntity>, range: PeriodRange, days: LocalDays, desk: Zone?, key: Any): Stays {
    val from = range.startMs(days); val to = range.endMs(days)
    val now = System.currentTimeMillis()
    // The visit you're in is saved as it was at the last fix, and is still going on.
    val here = vm.entries.value.maxByOrNull { it.endMs }?.takeIf { now - it.endMs < 120_000 }
    val spans = visits.map { v -> if (here != null && here.placeId == v.placeId && here.startMs == v.startMs) Span(v.startMs, here.endMs) else v.span }
        .filter { it.endMs > from && it.startMs < to }
    val list = spans.map { s ->
        val points = if (desk == null) emptyList() else vm.repo.db.points().between(maxOf(s.startMs, from), minOf(s.endMs, to) + 1).map { TrackPoint(it.timeMs, it.lat, it.lon, it.accuracyM, it.speedMps, null) }
        val known = HashMap<Span, Long?>()
        // Raw points may have been cleared, or never been there for an imported visit. Then the desk isn't known, which isn't the same as never being at it.
        Timesheet.Stay(s) { part ->
            known.getOrPut(part) { if (desk == null || points.none { it.timeMs in part.startMs..part.endMs }) null else SiteBreakdown.of(points, part.startMs, part.endMs, listOf(desk)).zoneMs[desk.name] }
        }
    }
    // Worked out here, off the main thread; showing it only looks it up.
    Timesheet.of(list, range, days, true)
    return Stays(key, list, here?.endMs)
}

/** One timesheet, as it's shown and as it's exported. */
private class Sheet(val place: PlaceEntity, val range: PeriodRange, val rows: List<TimesheetDay>, val desk: String?, val leaveOut: Boolean, val step: Int) {
    fun hours(min: Int?) = min?.let(Timesheet::hours) ?: "–"
    fun out(t: LocalTime?) = t?.format(clockFmt) ?: "now"
    private val home = rows.any { it.homeMin > 0 }
    private val onSite = rows.filter { !it.onlyHome }
    val header = listOf("Day", "In", "Out") + (if (desk != null) listOf(desk.takeIf { it.length <= 6 } ?: "Desk", "Away") else emptyList()) + (if (home) listOf("Home") else emptyList()) + "Total"
    private val known = rows.filter { it.deskMin != null }
    val cells = rows.map { r -> listOf(r.date.format(dayFmt), r.inAt.format(clockFmt), out(r.outAt)) + (if (desk != null) (if (r.onlyHome) listOf("", "") else listOf(hours(r.deskMin), hours(r.awayMin))) else emptyList()) + (if (home) listOf(if (r.homeMin > 0) hours(r.homeMin) else "") else emptyList()) + hours(r.totalMin) }
    val total = listOf("Total", "", "") + (if (desk != null) listOf(hours(known.sumOf { it.deskMin!! }.takeIf { known.isNotEmpty() }), hours(known.sumOf { it.awayMin!! }.takeIf { known.isNotEmpty() })) else emptyList()) + (if (home) listOf(hours(rows.sumOf { it.homeMin })) else emptyList()) + hours(rows.sumOf { it.totalMin })
    val notes = buildList {
        rows.filter { it.offSiteMin > 0 }.takeIf { it.isNotEmpty() }?.let { off ->
            add((if (leaveOut) "Left out as off site: " else "Off site, but counted: ") + off.joinToString(", ") { "${it.date.format(dayFmt)} ${Fmt.duration(it.offSiteMin * 60_000L)}" } + ".")
        }
        if (step > 1) add("In, out and breaks are rounded to $step minutes.")
        if (desk != null && known.size < onSite.size) add("Where a day shows –, its GPS points are gone or it was added by hand, so desk time isn't known. It's in the total only.")
        if (rows.any { it.homeMin > 0 && !it.onlyHome }) add("On days split with home, the time between the two isn't counted.")
        add("Hours are hours and minutes.")
    }

    fun pdf() = Pdf().apply {
        title("${place.name} timesheet", range.words())
        table(header, cells + listOf(total))
        notes.forEach { text(it, quiet = true) }
        if (known.isNotEmpty()) {
            heading("$desk and away from it")
            bars(known.map { Triple(it.date.format(dayFmt), it.deskMin!!, it.awayMin!!) }, WORK)
            text("Dark is $desk, pale is elsewhere on site. $desk time is $ESTIMATE.", quiet = true)
        }
    }
}

private const val WORK = 0xFFE07A2E

@Composable
private fun SheetView(s: Sheet) {
    Card {
        SheetRow(s.header, Quiet, FontWeight.Medium)
        s.cells.forEach { HorizontalDivider(color = Line); SheetRow(it, Ink, null) }
        HorizontalDivider(color = Line)
        SheetRow(s.total, Ink, FontWeight.Bold)
    }
    s.notes.forEach { Text(it, Modifier.padding(top = 6.dp), color = Quiet, fontSize = 12.sp) }
    val known = s.rows.filter { it.deskMin != null }
    if (known.isEmpty()) return
    SectionLabel("${s.desk} and away from it")
    Card {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            val max = known.maxOf { it.siteMin }.coerceAtLeast(1).toFloat()
            known.forEach { r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.date.format(dayFmt), Modifier.width(52.dp), color = Quiet, fontSize = 12.sp)
                    Row(Modifier.weight(1f)) {
                        val desk = r.deskMin!! / max; val away = r.awayMin!! / max
                        if (desk > 0) Box(Modifier.weight(desk).height(13.dp).background(Fmt.color(WORK), RoundedCornerShape(3.dp)))
                        if (away > 0) Box(Modifier.weight(away).height(13.dp).padding(start = 1.dp).background(Fmt.color(WORK).copy(alpha = 0.4f), RoundedCornerShape(3.dp)))
                        if (1 - desk - away > 0.001f) Box(Modifier.weight(1 - desk - away))
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(Fmt.color(WORK), 9.dp); Text(" ${s.desk}    ", color = Quiet, fontSize = 12.sp)
                Dot(Fmt.color(WORK).copy(alpha = 0.4f), 9.dp); Text(" Elsewhere on site", color = Quiet, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun SheetRow(cells: List<String>, color: Color, weight: FontWeight?) = Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
    cells.forEachIndexed { i, c ->
        Text(c, Modifier.weight(if (i == 0) 1.2f else 1f), color = color, fontSize = if (cells.size > 6) 12.5.sp else 13.5.sp, maxLines = 1, textAlign = if (i == 0) TextAlign.Start else TextAlign.End,
            fontWeight = weight ?: if (i == 0 || i == cells.lastIndex) FontWeight.SemiBold else FontWeight.Normal)
    }
}
