package app.lifedata.ui.screens

import app.lifedata.ui.tone
import app.lifedata.ui.Paper
import app.lifedata.ui.Ground
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.CategoryTree
import app.lifedata.core.DayGlance
import app.lifedata.core.DayPeek
import app.lifedata.core.DaySlice
import app.lifedata.core.DaySquare
import app.lifedata.ui.Card
import app.lifedata.ui.Dot
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import app.lifedata.ui.photoCount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

private val AwayColor: Color get() = tone(0xFFD9483B, 0xFFE4695D)
private val Blank: Color get() = tone(0xFFE3E3DE, 0xFF33373D)
private enum class Zoom(val label: String) { WEEK("Week"), MONTH("Month"), YEAR("Year") }

private fun colorOf(s: DaySquare?, tree: CategoryTree): Color = when {
    s == null -> Blank
    s.away -> AwayColor
    else -> s.categoryId?.let { tree.byId[it] }?.let { Fmt.color(it.colorArgb) } ?: Blank
}

private fun monday(d: LocalDate) = d.with(DayOfWeek.MONDAY)

/**
 * One square per day, coloured by what the day was mostly about, for the week, month or year
 * around [anchor]. Tapping a day shows a quick look at it, with buttons to open it.
 */
@Composable
fun DayGridCard(vm: MainViewModel, anchor: LocalDate, onAnchor: (LocalDate) -> Unit, onOpenDay: (LocalDate, Boolean) -> Unit) {
    val entries by vm.entries.collectAsState()
    val trips by vm.trips.collectAsState()
    val places by vm.places.collectAsState()
    val tree by vm.tree.collectAsState()
    val today = LocalDate.now(vm.zone)
    var zoom by rememberSaveable { mutableStateOf(Zoom.YEAR) }
    var selected by remember { mutableStateOf<LocalDate?>(null) }
    val days by vm.days.collectAsState()
    val counted by vm.counted.collectAsState()
    val glance = remember(entries, trips, places, counted, days) {
        DayGlance(entries, trips, places.associate { it.id to it.name }, counted.tree, days, System.currentTimeMillis(), counted.entries)
    }
    val from = when (zoom) { Zoom.WEEK -> monday(anchor); Zoom.MONTH -> anchor.withDayOfMonth(1); Zoom.YEAR -> anchor.withDayOfYear(1) }
    val to = when (zoom) { Zoom.WEEK -> from.plusWeeks(1); Zoom.MONTH -> from.plusMonths(1); Zoom.YEAR -> from.plusYears(1) }
    val squares by produceState<Map<LocalDate, DaySquare>>(emptyMap(), glance, from, to) {
        value = withContext(Dispatchers.Default) { glance.squares(from, minOf(to, today.plusDays(1))) }
    }
    LaunchedEffect(from, to) { if (selected?.let { it < from || it >= to } == true) selected = null }
    val pick: (LocalDate) -> Unit = { d -> if (!d.isAfter(today) && d >= from && d < to) { selected = if (selected == d) null else d } }

    Card {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Your days", Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Zoom.entries.forEach { z -> FilterChip(selected = z == zoom, onClick = { zoom = z }, label = { Text(z.label, fontSize = 12.sp) }) }
        }
        // The year is picked with the chips above the card; weeks and months step from here.
        if (zoom != Zoom.YEAR) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val step = { n: Long -> onAnchor(minOf(if (zoom == Zoom.WEEK) anchor.plusWeeks(n) else anchor.plusMonths(n), today)) }
            IconButton(onClick = { step(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Earlier") }
            val fmt = DateTimeFormatter.ofPattern("d MMM yyyy")
            Text(
                if (zoom == Zoom.MONTH) from.format(DateTimeFormatter.ofPattern("MMMM yyyy")) else "${from.format(DateTimeFormatter.ofPattern("d MMM"))} to ${to.minusDays(1).format(fmt)}",
                Modifier.weight(1f), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            )
            IconButton(onClick = { step(1) }, enabled = !to.isAfter(today)) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Later") }
        }
        when (zoom) {
            Zoom.WEEK -> WeekRows(glance, from, today, selected, tree, pick)
            Zoom.MONTH -> MonthGrid(squares, from, today, selected, tree, pick)
            Zoom.YEAR -> {
                HalfYear(squares, from, from.plusMonths(6), selected, tree, pick)
                HalfYear(squares, from.plusMonths(6), to, selected, tree, pick)
            }
        }
        selected?.let { d -> Peek(vm, glance, d, tree, onOpenDay) }
        Legend(squares.values, tree)
    }
}

/** Six months of squares, a column per week with Monday at the top. Half a year at a time keeps them big enough to tap. */
@Composable
private fun HalfYear(squares: Map<LocalDate, DaySquare>, from: LocalDate, to: LocalDate, selected: LocalDate?, tree: CategoryTree, onPick: (LocalDate) -> Unit) {
    val first = monday(from)
    val weeks = ChronoUnit.WEEKS.between(first, monday(to.minusDays(1))).toInt() + 1
    val pick by androidx.compose.runtime.rememberUpdatedState(onPick)
    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth()) {
            (0L until 6L).forEach { m ->
                Text(from.plusMonths(m).month.getDisplayName(TextStyle.SHORT, Locale.getDefault()), Modifier.weight(1f), color = Quiet, fontSize = 10.sp)
            }
        }
        Canvas(
            Modifier.fillMaxWidth().aspectRatio(weeks / 7f)
                .semantics { contentDescription = "Days from ${from.month.getDisplayName(TextStyle.FULL, Locale.getDefault())} to ${to.minusDays(1).month.getDisplayName(TextStyle.FULL, Locale.getDefault())}" }
                .pointerInput(from, weeks) {
                    detectTapGestures { o ->
                        val cell = size.width / weeks.toFloat()
                        val col = (o.x / cell).toInt().coerceIn(0, weeks - 1); val row = (o.y / cell).toInt().coerceIn(0, 6)
                        val d = first.plusDays(col * 7L + row)
                        if (d >= from && d < to) pick(d)
                    }
                },
        ) {
            val cell = size.width / weeks; val gap = 1.5.dp.toPx(); val r = CornerRadius(2.dp.toPx())
            var d = from
            while (d < to) {
                val n = ChronoUnit.DAYS.between(first, d).toInt()
                val at = Offset(n / 7 * cell + gap / 2, n % 7 * cell + gap / 2); val box = Size(cell - gap, cell - gap)
                drawRoundRect(colorOf(squares[d], tree), at, box, r)
                if (d == selected) drawRoundRect(Ink, at, box, r, style = Stroke(2.dp.toPx()))
                d = d.plusDays(1)
            }
        }
    }
}

@Composable
private fun MonthGrid(squares: Map<LocalDate, DaySquare>, from: LocalDate, today: LocalDate, selected: LocalDate?, tree: CategoryTree, onPick: (LocalDate) -> Unit) {
    val first = monday(from)
    val weeks = ChronoUnit.WEEKS.between(first, monday(from.plusMonths(1).minusDays(1))).toInt() + 1
    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            DayOfWeek.entries.forEach { Text(it.getDisplayName(TextStyle.NARROW, Locale.getDefault()), Modifier.weight(1f), color = Quiet, fontSize = 11.sp, textAlign = TextAlign.Center) }
        }
        repeat(weeks) { w ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(7) { i ->
                    val d = first.plusDays(w * 7L + i)
                    if (d.month != from.month) Box(Modifier.weight(1f))
                    else {
                        val c = colorOf(squares[d], tree)
                        Box(
                            Modifier.weight(1f).height(38.dp).background(c, RoundedCornerShape(6.dp))
                                .border(if (d == selected) 2.5.dp else 0.dp, if (d == selected) Ink else Color.Transparent, RoundedCornerShape(6.dp))
                                .clickable(enabled = !d.isAfter(today)) { onPick(d) }.padding(4.dp),
                        ) { Text("${d.dayOfMonth}", color = if (c == Blank) Quiet else Paper, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }
}

/** A week as seven bars, each running from midnight to midnight. */
@Composable
private fun WeekRows(glance: DayGlance, from: LocalDate, today: LocalDate, selected: LocalDate?, tree: CategoryTree, onPick: (LocalDate) -> Unit) {
    val slices by produceState<List<List<DaySlice>>>(emptyList(), glance, from) {
        value = withContext(Dispatchers.Default) { (0L..6L).map { glance.slices(from.plusDays(it)) } }
    }
    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
        (0..6).forEach { i ->
            val d = from.plusDays(i.toLong())
            Row(Modifier.fillMaxWidth().clickable(enabled = !d.isAfter(today)) { onPick(d) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(d.format(DateTimeFormatter.ofPattern("EEE d")), Modifier.width(56.dp), color = if (d == selected) Ink else Quiet, fontSize = 13.sp,
                    fontWeight = if (d == selected) FontWeight.Bold else FontWeight.Normal)
                DayBar(slices.getOrNull(i).orEmpty(), tree, 18, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun DayBar(slices: List<DaySlice>, tree: CategoryTree, height: Int, modifier: Modifier = Modifier) {
    Canvas(modifier.height(height.dp).background(Blank, RoundedCornerShape(3.dp))) {
        slices.forEach { s ->
            drawRect(tree.byId[s.categoryId]?.let { Fmt.color(it.colorArgb) } ?: Blank, Offset(s.from * size.width, 0f), Size((s.to - s.from) * size.width, size.height))
        }
    }
}

@Composable
private fun Peek(vm: MainViewModel, glance: DayGlance, day: LocalDate, tree: CategoryTree, onOpenDay: (LocalDate, Boolean) -> Unit) {
    val context = LocalContext.current
    val peek by produceState<DayPeek?>(null, glance, day) { value = withContext(Dispatchers.Default) { glance.peek(day) } }
    val photos by produceState(0, day) { value = 0; value = withContext(Dispatchers.IO) { photoCount(context, vm.startOf(day), vm.startOf(day.plusDays(1))) } }
    val weather = rememberWeather(vm, day)
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).background(Ground, RoundedCornerShape(12.dp)).padding(12.dp)) {
        Row {
            Text(day.format(DateTimeFormatter.ofPattern("EEEE d MMMM")), Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            weather?.let { Text(it.short, color = Quiet, fontSize = 14.sp) }
        }
        peek?.let { p ->
            DayBar(p.slices, tree, 10, Modifier.fillMaxWidth().padding(vertical = 8.dp))
            fun n(count: Int, one: String, many: String) = "$count ${if (count == 1) one else many}"
            val bits = if (p.slices.isEmpty()) listOf("Nothing recorded") else listOfNotNull(
                p.awayMs.takeIf { it >= 60_000 }?.let { "${Fmt.duration(it)} out" } ?: "At home",
                p.distanceM.takeIf { it >= 100 }?.let { Fmt.distance(it) },
                n(p.places, "place", "places") + if (p.newPlaces > 0) " (${p.newPlaces} new)" else "",
            )
            Text((bits + listOfNotNull(photos.takeIf { it > 0 }?.let { n(it, "photo", "photos") })).joinToString(" · "), color = Ink, fontSize = 13.sp)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { onOpenDay(day, true) }) { Text("Timeline") }
            TextButton(onClick = { onOpenDay(day, false) }) { Text("Open day") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(squares: Collection<DaySquare>, tree: CategoryTree) {
    val used = squares.mapNotNull { it.categoryId }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.mapNotNull { tree.byId[it.key] }
    FlowRow(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        used.forEach { c -> Row(verticalAlignment = Alignment.CenterVertically) { Dot(Fmt.color(c.colorArgb), 9.dp); Text(" ${c.name}", color = Quiet, fontSize = 11.sp) } }
        if (squares.any { it.away }) Row(verticalAlignment = Alignment.CenterVertically) { Dot(AwayColor, 9.dp); Text(" Away from home all day", color = Quiet, fontSize = 11.sp) }
    }
    Text("Coloured by where most of 7 am to 9 pm went. Tap a day for a closer look.", Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp), color = Quiet, fontSize = 11.sp)
}
