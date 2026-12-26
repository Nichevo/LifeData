package app.lifedata.ui.screens

import app.lifedata.ui.tone
import app.lifedata.ui.Paper
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.AverageDay
import app.lifedata.core.Compare
import app.lifedata.core.ComparedCategory
import app.lifedata.core.PeriodRange
import app.lifedata.core.Sleep
import app.lifedata.core.TripAway
import app.lifedata.core.words
import app.lifedata.data.ShownTime
import app.lifedata.ui.Accent
import app.lifedata.ui.Card
import app.lifedata.ui.Dot
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.Looks
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private enum class CompareHow { LAST_YEAR, AROUND, TRIPS, OTHER }

/** What's being compared. [aName] and [bName] are for trips away, which have names of their own. */
private data class Sides(val how: CompareHow, val a: PeriodRange, val b: PeriodRange, val aName: String? = null, val bName: String? = null)

private val sidesSaver = listSaver<Sides, Any>(
    save = { s -> listOf(s.how.name, s.a.start.toEpochDay(), s.a.endExclusive.toEpochDay(), s.b.start.toEpochDay(), s.b.endExclusive.toEpochDay(), s.aName.orEmpty(), s.bName.orEmpty()) },
    restore = { l ->
        fun range(i: Int) = PeriodRange(LocalDate.ofEpochDay(l[i] as Long), LocalDate.ofEpochDay(l[i + 1] as Long))
        Sides(CompareHow.valueOf(l[0] as String), range(1), range(3), (l[5] as String).ifEmpty { null }, (l[6] as String).ifEmpty { null })
    },
)

/** Both sides, or null where nothing was recorded. */
private class Compared(val a: AverageDay?, val b: AverageDay?, val rows: List<ComparedCategory>)

private fun count(r: PeriodRange) = Compare.length(r).let { if (it == 1L) "1 day" else "$it days" }
private fun TripAway.range() = PeriodRange(start, end.plusDays(1))

/** Any two stretches of time, as an average day in each, side by side. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CompareView(vm: MainViewModel) {
    val today = LocalDate.now(vm.zone)
    var sides by rememberSaveable(stateSaver = sidesSaver) {
        // This month so far, or the last four weeks when it has barely begun.
        val a = PeriodRange(if (today.dayOfMonth < 7) today.minusDays(27) else today.withDayOfMonth(1), today.plusDays(1))
        mutableStateOf(Sides(CompareHow.LAST_YEAR, a, Compare.yearBefore(a)))
    }
    val time by vm.shownTime.collectAsState()
    val plain by vm.entries.collectAsState()
    val tree by vm.tree.collectAsState()
    val trips by vm.trips.collectAsState()
    val away by vm.away.collectAsState()
    var changing by remember { mutableStateOf<Char?>(null) }
    var pickingDate by remember { mutableStateOf(false) }

    val compared by produceState<Compared?>(null, sides, time, trips) {
        value = withContext(Dispatchers.Default) { work(sides, time, plain, tree, trips, System.currentTimeMillis()) }
    }
    val awayTrips = away?.trips.orEmpty().sortedByDescending { it.start }

    fun trips(a: TripAway, b: TripAway) { sides = Sides(CompareHow.TRIPS, a.range(), b.range(), a.name, b.name) }

    Card(Modifier.padding(top = 12.dp)) {
        SideRow('A', sides.aName ?: sides.a.words(), when (sides.how) {
            CompareHow.TRIPS -> sides.a.words()
            CompareHow.AROUND -> "The ${count(sides.a)} from ${Fmt.day(sides.a.start)}"
            else -> count(sides.a)
        }) { if (sides.how == CompareHow.AROUND) pickingDate = true else changing = 'A' }
        SideRow('B', sides.bName ?: sides.b.words(), when (sides.how) {
            CompareHow.TRIPS -> sides.b.words()
            CompareHow.AROUND -> "The ${count(sides.b)} before it"
            CompareHow.LAST_YEAR -> "The same ${count(sides.b)} in ${sides.b.start.year}"
            CompareHow.OTHER -> count(sides.b)
        }) { if (sides.how == CompareHow.AROUND) pickingDate = true else changing = 'B' }
    }
    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(sides.how == CompareHow.LAST_YEAR, { sides = Sides(CompareHow.LAST_YEAR, sides.a, Compare.yearBefore(sides.a)) }, { Text("Same time last year") })
        FilterChip(sides.how == CompareHow.AROUND, { pickingDate = true }, { Text("Before and after a date") })
        FilterChip(sides.how == CompareHow.TRIPS, { trips(awayTrips[0], awayTrips[1]) }, { Text("Two trips away") }, enabled = awayTrips.size >= 2)
    }

    val c = compared
    if (c == null) Text("Working it out…", Modifier.padding(vertical = 20.dp), color = Quiet)
    else if (c.a == null || c.b == null) Card(Modifier.padding(top = 8.dp)) {
        val none = when { c.a == null && c.b == null -> "either stretch"; c.a == null -> sides.aName ?: sides.a.words(); else -> sides.bName ?: sides.b.words() }
        Text("Nothing was recorded for $none, so there's nothing to compare yet. Tap Change to pick other dates.", Modifier.padding(14.dp), color = Ink, fontSize = 14.sp)
    } else Result(c.a, c.b, c.rows)

    if (pickingDate) DateDialog(today, sides.a.start.takeIf { sides.how == CompareHow.AROUND }, { pickingDate = false }) { d ->
        Compare.around(d, today).let { (after, before) -> sides = Sides(CompareHow.AROUND, after, before) }
    }
    changing?.let { side ->
        val current = if (side == 'A') sides.a else sides.b
        if (sides.how == CompareHow.TRIPS) TripDialog(awayTrips, { changing = null }) { t ->
            sides = if (side == 'A') sides.copy(a = t.range(), aName = t.name) else sides.copy(b = t.range(), bName = t.name)
        } else RangeDialog(today, current, { changing = null }) { r ->
            sides = when {
                side == 'B' -> Sides(CompareHow.OTHER, sides.a, r)
                sides.how == CompareHow.LAST_YEAR -> Sides(CompareHow.LAST_YEAR, r, Compare.yearBefore(r))
                else -> sides.copy(a = r)
            }
        }
    }
}

private fun work(sides: Sides, time: ShownTime, plain: List<app.lifedata.core.TimeEntry>, tree: app.lifedata.core.CategoryTree, trips: List<app.lifedata.core.TripInfo>, now: Long): Compared {
    val days = time.rollups.days
    // Sleep known on one side only would look like less time at home on that side.
    val apart = listOf(sides.a, sides.b).all { r -> time.asleep.any { it.wokeMs in r.startMs(days) until r.endMs(days) } }
    val compare = if (apart) Compare(time.entries, trips, Sleep.tree(tree), days, now) else Compare(plain, trips, tree, days, now)
    val a = compare.average(sides.a); val b = compare.average(sides.b)
    return Compared(a, b, if (a != null && b != null) compare.categories(a, b) else emptyList())
}

@Composable
private fun SideRow(letter: Char, title: String, detail: String, onChange: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onChange).heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Box(Modifier.size(28.dp).background(if (letter == 'A') Ink else tone(0xFFDADADA, 0xFF44484F), RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
        Text("$letter", color = if (letter == 'A') Paper else Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
    Column(Modifier.weight(1f)) {
        Text(title, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(detail, color = Quiet, fontSize = 12.5.sp)
    }
    Text("Change", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Result(a: AverageDay, b: AverageDay, rows: List<ComparedCategory>) {
    Card(Modifier.padding(top = 8.dp)) {
        Column(Modifier.padding(14.dp)) {
            Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Your average day", Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(if (Looks.dark) "Bright is A, dim is B" else "Dark is A, pale is B", color = Quiet, fontSize = 12.sp)
            }
            val max = rows.maxOfOrNull { maxOf(it.aMs, it.bMs) }?.coerceAtLeast(1) ?: 1
            rows.forEach { r ->
                val color = Fmt.color(r.category.colorArgb)
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Dot(color, 10.dp)
                    Text("  " + r.category.name, Modifier.weight(1f), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(Fmt.delta(r.deltaMs), color = if (kotlin.math.abs(r.deltaMs) < 60_000) Quiet else deltaColor(r.deltaMs), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                Bar(r.aMs, max, color, Ink)
                Bar(r.bMs, max, color.copy(alpha = 0.4f), Quiet)
            }
        }
    }
    Card(Modifier.padding(top = 12.dp)) {
        fun km(m: Double) = "%.1f km".format(m / 1000)
        Both("Walked each day", null, km(a.walkedM), km(b.walkedM))
        Both("Driven each day", null, km(a.drivenM), km(b.drivenM))
        Both("Places visited", if (a.newPlaces > 0) "${a.newPlaces} of them new" else null, "${a.places}", "${b.places}")
    }
    Text("Averaged over the days with something recorded: ${dayCount(a.days)} in A and ${dayCount(b.days)} in B.", Modifier.padding(top = 8.dp), color = Quiet, fontSize = 12.sp)
}

private fun dayCount(d: Double) = kotlin.math.ceil(d).toInt().let { if (it == 1) "1 day" else "$it days" }

@Composable
private fun Bar(ms: Long, max: Long, color: Color, text: Color) = Row(Modifier.fillMaxWidth().padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
    // The label needs room too, so the longest bar stops short of the edge.
    val share = (ms.toFloat() / max * 0.76f).coerceIn(0.012f, 0.76f)
    Box(Modifier.fillMaxWidth(share).height(9.dp).background(color, RoundedCornerShape(3.dp)))
    Text(" " + Fmt.duration(ms), color = text, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = if (text == Ink) FontWeight.SemiBold else FontWeight.Normal)
}

@Composable
private fun Both(title: String, detail: String?, a: String, b: String) = Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(title, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        detail?.let { Text(it, color = Quiet, fontSize = 12.5.sp) }
    }
    Text(a, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    Text(" / $b", color = Quiet, fontSize = 14.sp)
}

private fun utc(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
private fun day(utcMs: Long) = Instant.ofEpochMilli(utcMs).atZone(ZoneOffset.UTC).toLocalDate()

@OptIn(ExperimentalMaterial3Api::class)
private class UpTo(private val last: LocalDate) : SelectableDates {
    override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= utc(last)
    override fun isSelectableYear(year: Int) = year <= last.year
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateDialog(today: LocalDate, current: LocalDate?, onClose: () -> Unit, onPick: (LocalDate) -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = current?.let(::utc), selectableDates = remember { UpTo(today) })
    DatePickerDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(enabled = state.selectedDateMillis != null, onClick = { state.selectedDateMillis?.let { onPick(day(it)) }; onClose() }) { Text("Compare") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    ) { DatePicker(state, title = { Text("The day things changed", Modifier.padding(start = 24.dp, top = 16.dp)) }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RangeDialog(today: LocalDate, current: PeriodRange, onClose: () -> Unit, onPick: (PeriodRange) -> Unit) {
    val state = rememberDateRangePickerState(utc(current.start), utc(minOf(current.endExclusive.minusDays(1), today)), selectableDates = remember { UpTo(today) })
    DatePickerDialog(
        onDismissRequest = onClose,
        confirmButton = {
            TextButton(enabled = state.selectedStartDateMillis != null, onClick = {
                state.selectedStartDateMillis?.let { s -> onPick(PeriodRange(day(s), day(state.selectedEndDateMillis ?: s).plusDays(1))) }
                onClose()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    ) { DateRangePicker(state, Modifier.weight(1f), title = { Text("First and last day", Modifier.padding(start = 24.dp, top = 16.dp)) }) }
}

@Composable
private fun TripDialog(trips: List<TripAway>, onClose: () -> Unit, onPick: (TripAway) -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text("Which trip?") },
    text = {
        LazyColumn {
            items(trips) { t ->
                Column(Modifier.fillMaxWidth().clickable { onPick(t); onClose() }.heightIn(min = 48.dp).padding(vertical = 6.dp)) {
                    Text(t.name, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(t.range().words(), color = Quiet, fontSize = 12.5.sp)
                }
            }
        }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
)
