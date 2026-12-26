package app.lifedata.ui.screens

import app.lifedata.ui.tone
import app.lifedata.ui.Paper
import app.lifedata.ui.Accent
import app.lifedata.ui.Good
import app.lifedata.ui.Track
import app.lifedata.ui.Less
import app.lifedata.ui.Danger
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.Answer
import app.lifedata.core.InsightEngine
import app.lifedata.core.MonthChanges
import app.lifedata.core.Records
import app.lifedata.core.Routine
import app.lifedata.core.UnusualDay
import app.lifedata.core.YearReview
import app.lifedata.ui.Card
import app.lifedata.ui.Dot
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import app.lifedata.ui.ScreenTitle
import app.lifedata.ui.SectionLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val Up: Color get() = Good
private val Down: Color get() = Danger
private val timeFmt = DateTimeFormatter.ofPattern("h:mm a")
private fun t(lt: LocalTime?) = lt?.format(timeFmt)?.lowercase() ?: "–"

@Composable
fun InsightsScreen(
    vm: MainViewModel, onOpenDay: (day: LocalDate, timeline: Boolean) -> Unit, onNeedsALook: () -> Unit, onRoute: (from: Long, to: Long) -> Unit, onAway: (moment: Long) -> Unit, onMonth: (YearMonth) -> Unit,
) {
    val entries by vm.entries.collectAsState()
    val places by vm.places.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val days by vm.days.collectAsState()
    val journeys by vm.journeys.collectAsState()
    val counted by vm.counted.collectAsState()
    val engine by produceState<InsightEngine?>(null, entries, places, counted, days, journeys) {
        value = withContext(Dispatchers.Default) {
            InsightEngine(entries, places.associate { it.id to it.name }, places.associate { it.id to it.city }, counted.tree, days, System.currentTimeMillis(), journeys = journeys?.map { it.span }, counted = counted.entries)
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        ScreenTitle("Insights", "From your own places and time, worked out on this phone")
        val look by vm.needsALook.collectAsState()
        if (look.size > 0) Card(Modifier.padding(bottom = 10.dp).clickable(onClick = onNeedsALook)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Needs a look: ${look.size} ${if (look.size == 1) "thing" else "things"} to tidy", Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text("›", color = Quiet, fontSize = 18.sp)
            }
        }
        val tabs = listOf("Feed", "Routine", "Map", "Year", "Ask")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            tabs.forEachIndexed { i, l -> SegmentedButton(selected = tab == i, onClick = { tab = i }, shape = SegmentedButtonDefaults.itemShape(i, tabs.size)) { Text(l) } }
        }
        val e = engine
        if (e == null) Text("Working it out…", Modifier.padding(vertical = 20.dp), color = Quiet)
        else when (tab) {
            0 -> Feed(vm, e)
            1 -> RoutineView(vm, e, onRoute)
            2 -> HeatView(vm, entries, places)
            3 -> YearView(vm, e, onOpenDay, onAway, onMonth)
            else -> AskView(e)
        }
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun Line(left: String, right: String, color: Color = Ink, dot: Long? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        dot?.let { Dot(Fmt.color(it), 9.dp); Spacer(Modifier.width(8.dp)) }
        Text(left, Modifier.weight(1f), color = Ink, fontSize = 14.sp)
        Text(right, color = color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Para(text: String) = Text(text, Modifier.padding(horizontal = 14.dp, vertical = 6.dp), color = Ink, fontSize = 14.sp)

@Composable
private fun Bars(values: List<Pair<String, Double>>, color: Color, highlight: Int? = null) {
    if (values.isEmpty()) return
    val max = values.maxOf { it.second }.coerceAtLeast(1e-9)
    Canvas(Modifier.fillMaxWidth().height(70.dp).padding(horizontal = 14.dp, vertical = 4.dp)) {
        val gap = 4.dp.toPx(); val w = (size.width - gap * (values.size - 1)) / values.size
        values.forEachIndexed { i, (_, v) ->
            val h = (size.height * (v / max)).toFloat().coerceAtLeast(2f)
            drawRoundRect(if (highlight == null || highlight == i) color else color.copy(alpha = 0.35f), Offset(i * (w + gap), size.height - h), Size(w, h), CornerRadius(3.dp.toPx()))
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
        Text(values.first().first, Modifier.weight(1f), color = Quiet, fontSize = 11.sp)
        Text(values.last().first, color = Quiet, fontSize = 11.sp)
    }
}

// ---- Feed ----------------------------------------------------------------------------------

@Composable
private fun Feed(vm: MainViewModel, e: InsightEngine) {
    val tree by vm.tree.collectAsState()
    val today = LocalDate.now(vm.zone)
    val month = YearMonth.from(today).minusMonths(1)
    val data by produceState<FeedData?>(null, e) {
        value = withContext(Dispatchers.Default) { FeedData(e.monthChanges(month), e.unusualDays(), e.records(), e.onThisDay(), e.placeShare()) }
    }
    val d = data ?: return Text("Working it out…", Modifier.padding(vertical = 20.dp), color = Quiet)

    val c = d.changes
    SectionLabel("What changed in ${month.month.getDisplayName(TextStyle.FULL, Locale.getDefault())}")
    Card {
        if (c.newRegulars.isEmpty() && c.dropped.isEmpty() && c.shifts.isEmpty()) Para("A steady month: no big changes from the month before.")
        c.newRegulars.forEach { Line("New regular: ${it.name}", "${it.visits} visits", dot = 0xFF7B5CD6) }
        c.dropped.forEach { Line("Stopped going: ${it.name}", "0 visits, was ${it.previousVisits}", dot = 0xFFC2417A) }
        c.shifts.forEach { s ->
            val diff = s.ms - s.previousMs
            Line(s.name, (if (diff > 0) "+" else "−") + Fmt.duration(diff) + " (" + (if (s.perDayChangeMs >= 0) "+" else "−") + Fmt.duration(s.perDayChangeMs) + " a day)",
                if (diff >= 0) Up else Down, tree.byId[s.categoryId]?.colorArgb)
        }
    }

    if (d.unusual.isNotEmpty()) {
        SectionLabel("Unusual days")
        Card { d.unusual.forEach { u -> UnusualLine(u) } }
    }

    SectionLabel("Records and streaks")
    Card { RecordLines(d.records) }

    if (d.onThisDay.isNotEmpty()) {
        SectionLabel("On this day")
        Card { d.onThisDay.take(4).forEach { o -> Para("${o.yearsAgo} ${if (o.yearsAgo == 1) "year" else "years"} ago: " + o.lines.joinToString("; ")) } }
    }

    d.share?.let { s ->
        SectionLabel("Where you go for ${s.categoryName.lowercase()} (last 90 days)")
        Card {
            s.shares.forEach { sh ->
                Column(Modifier.padding(horizontal = 14.dp, vertical = 5.dp)) {
                    Row { Text(sh.name, Modifier.weight(1f), color = Ink, fontSize = 14.sp); Text("%.0f%%".format(sh.fraction * 100), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
                    Box(Modifier.fillMaxWidth().height(6.dp).background(Track, RoundedCornerShape(3.dp))) {
                        Box(Modifier.fillMaxWidth(sh.fraction.toFloat()).height(6.dp).background(Fmt.color(0xFFC2417A), RoundedCornerShape(3.dp)))
                    }
                }
            }
        }
    }
}

private data class FeedData(val changes: MonthChanges, val unusual: List<UnusualDay>, val records: Records, val onThisDay: List<app.lifedata.core.OnThisDay>, val share: app.lifedata.core.PlaceShare?)

@Composable
private fun UnusualLine(u: UnusualDay) {
    val day = u.date.format(DateTimeFormatter.ofPattern("EEEE d MMM"))
    val more = u.awayMs - u.usualAwayMs
    val parts = buildList {
        if (kotlin.math.abs(more) >= 2 * 3_600_000L) add("out ${Fmt.duration(u.awayMs)}, ${if (more > 0) "about ${Fmt.duration(more)} more" else "${Fmt.duration(more)} less"} than a usual ${u.date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())}")
        if (u.newPlaces.isNotEmpty()) add("somewhere new: " + u.newPlaces.joinToString(", "))
    }
    Para("$day: " + parts.joinToString("; ") + ".")
}

@Composable
private fun RecordLines(r: Records) {
    if (r.longestAwayMs > 0) Line("Longest away from home", Fmt.duration(r.longestAwayMs).let { if (r.longestAwayMs > 2 * 86_400_000L) "%.0f days".format(r.longestAwayMs / 86_400_000.0) else it } + (r.longestAwayWhere?.let { ", $it" } ?: ""))
    r.mostPlacesDate?.let { Line("Most places in one day", "${r.mostPlacesInDay}, ${it.format(DateTimeFormatter.ofPattern("d MMM yyyy"))}") }
    if (r.streakWeeks >= 2) Line("${r.streakCategory} streak", "${r.streakWeeks} weeks running", Up)
    r.longestVisitPlace?.let { Line("Longest single visit", "${Fmt.duration(r.longestVisitMs)}, $it") }
}

// ---- Routine -------------------------------------------------------------------------------

@Composable
private fun RoutineView(vm: MainViewModel, e: InsightEngine, onRoute: (Long, Long) -> Unit) {
    val tree by vm.tree.collectAsState()
    val r by produceState<Routine?>(null, e) { value = withContext(Dispatchers.Default) { e.routine() } }
    val routine = r ?: return Text("Working it out…", Modifier.padding(vertical = 20.dp), color = Quiet)

    val learning = routine.daysOfData < routine.weeks * 7
    SectionLabel(if (learning) "A typical week (from ${routine.daysOfData} ${if (routine.daysOfData == 1) "day" else "days"} so far)" else "A typical week (last ${routine.weeks} weeks)")
    Card {
        Column(Modifier.padding(14.dp)) {
            if (learning) Text("Still learning: this fills in as LifeData sees more of your weeks, and gets steadier each week. Days not seen yet stay blank.",
                color = Quiet, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
            Row { Spacer(Modifier.width(34.dp)); "MTWTFSS".forEach { Text(it.toString(), Modifier.weight(1f), color = Quiet, fontSize = 11.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center) } }
            (5..23).forEach { h ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (h % 3 == 0) LocalTime.of(h, 0).format(DateTimeFormatter.ofPattern("ha")).lowercase() else "", Modifier.width(34.dp), color = Quiet, fontSize = 10.sp)
                    (0..6).forEach { d ->
                        val cat = routine.grid[d][h]
                        Box(Modifier.weight(1f).height(12.dp).padding(1.dp).background(cat?.let { Fmt.color(tree.byId[it]?.colorArgb ?: 0xFFB5CBEF) } ?: tone(0xFFF3F3F1, 0xFF26292E), RoundedCornerShape(2.dp)))
                    }
                }
            }
            val used = routine.grid.flatten().filterNotNull().distinct()
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                used.take(6).forEach { id -> Row(verticalAlignment = Alignment.CenterVertically) { Dot(Fmt.color(tree.byId[id]?.colorArgb ?: 0xFF9AA0A6), 9.dp); Text(" " + (tree.byId[id]?.name ?: ""), color = Quiet, fontSize = 11.sp) } }
            }
        }
    }

    val u = routine.usual
    SectionLabel("Usual times (weekdays)")
    Card {
        Line("Leave home", t(u.leaveHome) + (u.spreadMin?.let { " ± $it min" } ?: ""))
        Line("Get to work", t(u.arriveWork))
        Line("Leave work", t(u.leaveWork) + (u.leaveWorkFriday?.let { ", Fridays ${t(it)}" } ?: ""))
        Line("Home by", t(u.homeBy))
    }
    routine.commute?.let { c ->
        SectionLabel("Commute, home to work")
        Card {
            Line("Average", Fmt.duration(c.avgMs) + " (${c.trips} ${if (c.trips == 1) "trip" else "trips"} so far)")
            c.byWeekday.minByOrNull { it.value }?.let { Line("Fastest day", "${it.key.getDisplayName(TextStyle.SHORT, Locale.getDefault())}, ${Fmt.duration(it.value)}", Up) }
            c.byWeekday.maxByOrNull { it.value }?.let { Line("Slowest day", "${it.key.getDisplayName(TextStyle.SHORT, Locale.getDefault())}, ${Fmt.duration(it.value)}", Down) }
            c.earlySavesMs?.let { Line("Leaving 10+ min earlier saves", "about ${Fmt.duration(it)}", Up) }
        }
    }
    RegularRoutes(vm, onRoute)
    SectionLabel("Weekdays vs weekends")
    Card {
        Line("Time out of home, weekday", Fmt.duration(routine.split.weekdayAwayMs))
        Line("Time out of home, weekend day", Fmt.duration(routine.split.weekendAwayMs))
        Line("Places per weekend day", "%.1f".format(routine.split.placesPerWeekendDay))
    }
}

// ---- Map (heatmap) ----------------------------------------------------------------------------

/** Colour by rank: pale yellow for places you pass through, deep red for where you spend most time. */
private fun heatColor(rank: Double): Long = when {
    rank < 0.3 -> 0xFFFFE08A
    rank < 0.55 -> 0xFFFDB04B
    rank < 0.75 -> 0xFFF46D43
    rank < 0.92 -> 0xFFD73027
    else -> 0xFFA50026
}

@Composable
private fun HeatView(vm: MainViewModel, entries: List<app.lifedata.core.TimeEntry>, places: List<app.lifedata.data.PlaceEntity>) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val periods = listOf("Week" to 7, "Month" to 31, "Year" to 365, "All time" to 36500)
    val sizes = listOf("Fine, ~75 m" to 75.0, "Street, 300 m" to 300.0, "Suburb, 1.5 km" to 1500.0)
    var period by rememberSaveable { mutableIntStateOf(1) }
    var size by rememberSaveable { mutableIntStateOf(0) }
    // The visit you're in grows every minute; that alone isn't worth redrawing the map for.
    val worked = remember { intArrayOf(-1, -1) }
    val cells by produceState<List<app.lifedata.core.HexCell>?>(null, entries.size, places, period, size) {
        if (worked[0] != period || worked[1] != size) value = null
        worked[0] = period; worked[1] = size
        value = withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val from = now - periods[period].second * 86_400_000L
            val byId = places.associateBy { it.id }
            // Stays count at the place; travel is spread along the recorded route.
            val stays = entries.filter { it.placeId != null && it.endMs > from }.mapNotNull { e ->
                byId[e.placeId]?.let { p -> app.lifedata.core.Dwell(p.lat, p.lon, minOf(e.endMs, now) - maxOf(e.startMs, from)) }
            }
            val trips = entries.filter { it.placeId == null && it.endMs > from }
            val db = (context.applicationContext as app.lifedata.LifeDataApp).db
            val moving = trips.flatMap { t ->
                app.lifedata.core.HexBin.alongRoute(db.points().between(t.startMs, t.endMs + 1).filter { it.accuracyM <= 50f }.map { it.timeMs to (it.lat to it.lon) })
            }
            app.lifedata.core.HexBin.bin(stays + moving, sizes[size].second)
        }
    }
    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        periods.forEachIndexed { i, (l, _) -> FilterChip(selected = period == i, onClick = { period = i }, label = { Text(l) }) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        sizes.forEachIndexed { i, (l, _) -> FilterChip(selected = size == i, onClick = { size = i }, label = { Text(l, fontSize = 12.sp) }) }
    }
    val list = cells
    Box(Modifier.fillMaxWidth().height(480.dp).padding(top = 6.dp).clip(RoundedCornerShape(16.dp))) {
        app.lifedata.ui.DayMap(route = emptyList(), pins = emptyList(), modifier = Modifier.fillMaxSize(),
            hexes = list.orEmpty().map { it.corners to heatColor(it.rank) }, fitKey = period)
        if (list == null) Text("Working it out…", Modifier.align(Alignment.Center).background(Paper, RoundedCornerShape(8.dp)).padding(8.dp), color = Quiet)
    }
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Less time ", color = Quiet, fontSize = 11.sp)
        listOf(0.1, 0.4, 0.65, 0.85, 1.0).forEach { Box(Modifier.width(26.dp).height(10.dp).background(Fmt.color(heatColor(it)).copy(alpha = 0.6f))) }
        Text(" more time", color = Quiet, fontSize = 11.sp)
    }
    list?.let { l ->
        Para("${l.size} spots. Colours are by rank, so a place you visit now and then still shows even next to home. Fine hexes are about the size of a phone's GPS accuracy.")
    }
}

// ---- Year ----------------------------------------------------------------------------------

private fun yearAnchor(year: Int, today: LocalDate) = if (year == today.year) today else LocalDate.of(year, 12, 31)

@Composable
private fun YearView(vm: MainViewModel, e: InsightEngine, onOpenDay: (LocalDate, Boolean) -> Unit, onAway: (Long) -> Unit, onMonth: (YearMonth) -> Unit) {
    val today = LocalDate.now(vm.zone)
    val thisYear = today.year
    val years = e.visits.map { vm.days.value.date(it.startMs).year }.distinct().sortedDescending().ifEmpty { listOf(thisYear) }
    // The day the grid is centred on; its year is the one reviewed below.
    var anchor by remember { mutableStateOf(yearAnchor(years.first(), today)) }
    val year = anchor.year
    val y by produceState<YearReview?>(null, e, year) { value = withContext(Dispatchers.Default) { e.year(year) } }

    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        years.forEach { yr -> FilterChip(selected = yr == year, onClick = { anchor = yearAnchor(yr, today) }, label = { Text("$yr") }) }
    }
    // Last month, or the last one of the year being looked at.
    val month = if (year == thisYear) YearMonth.from(today).minusMonths(1) else YearMonth.of(year, 12)
    Card(Modifier.padding(top = 6.dp).clickable { onMonth(month) }) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Monthly recap", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text("${month.format(DateTimeFormatter.ofPattern("MMMM yyyy"))} on one page, or any other month", color = Quiet, fontSize = 12.5.sp)
            }
            Text("›", color = Quiet, fontSize = 18.sp)
        }
    }
    Spacer(Modifier.height(10.dp))
    DayGridCard(vm, anchor, { anchor = it }, onOpenDay)
    AwaySection(vm, year, onAway)
    val r = y ?: return Text("Working it out…", Modifier.padding(vertical = 20.dp), color = Quiet)
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Stat("${r.places}", "places", Modifier.weight(1f)); Stat("${r.newPlaces}", "new this year", Modifier.weight(1f)); Stat("${r.towns}", "towns", Modifier.weight(1f))
    }
    SectionLabel("Most time")
    Card { r.topByTime.forEachIndexed { i, p -> Line("${i + 1}. ${p.name}", Fmt.duration(p.ms)) } }
    if (r.topByVisits.isNotEmpty()) {
        SectionLabel("Places you went to most often")
        Card { r.topByVisits.forEach { p -> Line(p.name, "${p.visits} visits") } }
    }
    SectionLabel("Time out of home, by month")
    Card {
        Bars(r.awayByMonth.mapIndexed { i, v -> java.time.Month.of(i + 1).getDisplayName(TextStyle.NARROW, Locale.getDefault()) to v.toDouble() }, Fmt.color(0xFF7FA3E3), r.busiestMonth?.minus(1))
        r.busiestMonth?.let { Para("${java.time.Month.of(it).getDisplayName(TextStyle.FULL, Locale.getDefault())} was your busiest month out and about.") }
    }
    if (r.firstPlace != null || r.newFavourite != null) {
        SectionLabel("Firsts")
        Card {
            r.firstPlace?.let { Para("First outing of the year: $it, ${r.firstPlaceDate?.format(DateTimeFormatter.ofPattern("d MMM"))}.") }
            r.newFavourite?.let { Para("Newest favourite: $it, since ${r.newFavouriteSince?.format(DateTimeFormatter.ofPattern("d MMMM"))}.") }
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

// ---- Ask -----------------------------------------------------------------------------------

@Composable
private fun AskView(e: InsightEngine) {
    var q by rememberSaveable { mutableStateOf("") }
    var answer by remember { mutableStateOf<Answer?>(null) }
    var kind by rememberSaveable { mutableStateOf("How often did I go to") }
    var period by rememberSaveable { mutableStateOf("this year") }
    fun run(text: String) { q = text; answer = e.ask(text) }

    Card(Modifier.padding(top = 12.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(q, { q = it }, label = { Text("Your question") }, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { run(q) }),
                trailingIcon = { TextButton(onClick = { run(q) }, enabled = q.isNotBlank()) { Text("Ask") } })
            Text("Or build one:", color = Quiet, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("How often did I go to", "How much time at", "When did I last go to").forEach { k ->
                    FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.substringBefore(" did").substringBefore(" at").substringBefore(" go"), fontSize = 12.sp) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("this week", "this month", "this year", "last year").forEach { p ->
                    FilterChip(selected = period == p, onClick = { period = p }, label = { Text(p, fontSize = 12.sp) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("the gym", "work", "Supermarkets", "Shopping").forEach { w ->
                    FilterChip(selected = false, onClick = { run(if (kind.startsWith("When")) "$kind $w" else "$kind $w $period") }, label = { Text(w, fontSize = 12.sp) })
                }
            }
        }
    }
    answer?.let { a ->
        SectionLabel("Answer" + if (a.understood.isNotBlank()) " (${a.understood})" else "")
        Card {
            Text(a.headline, Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp), color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Para(a.detail)
            Bars(a.series, Fmt.color(0xFF7B5CD6))
            Spacer(Modifier.height(8.dp))
        }
    }
    SectionLabel("Try asking")
    Card {
        listOf(
            "How often did I go to the gym this year?", "How much time did I spend at work last month?",
            "Where do I go most on Saturdays?", "How long is my commute?", "When did I last go to the supermarket?",
        ).forEach { s -> Text(s, Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { run(s) }.padding(horizontal = 14.dp, vertical = 12.dp), color = Accent, fontSize = 14.sp) }
    }
}
