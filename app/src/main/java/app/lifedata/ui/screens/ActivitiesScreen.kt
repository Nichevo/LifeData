package app.lifedata.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.ActivityTotal
import app.lifedata.core.Period
import app.lifedata.core.Span
import app.lifedata.core.TrackedTime
import app.lifedata.ui.Accent
import app.lifedata.ui.Card
import app.lifedata.ui.Fmt
import app.lifedata.ui.HistoryChart
import app.lifedata.ui.Ink
import app.lifedata.ui.Line
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.PeriodPicker
import app.lifedata.ui.PeriodStepper
import app.lifedata.ui.Quiet
import app.lifedata.ui.ScreenTitle
import app.lifedata.ui.SectionLabel
import app.lifedata.ui.TotalRow
import app.lifedata.ui.barsAround
import app.lifedata.ui.historyCount
import app.lifedata.ui.names
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private const val NO_COLOR = 0xFF9AA0A6

@Composable
private fun rememberTracked(vm: MainViewModel): TrackedTime {
    val worked by vm.worked.collectAsState()
    val entries by vm.entries.collectAsState()
    val tree by vm.tree.collectAsState()
    return remember(worked, entries, tree) { TrackedTime(worked.tracked, entries, tree) }
}

/** "40m at work, 1h 20m from home", or null when it isn't known. */
private fun whereWords(workplaceMs: Long, homeMs: Long): String? =
    listOfNotNull("${Fmt.duration(workplaceMs)} at work".takeIf { workplaceMs >= 60_000 }, "${Fmt.duration(homeMs)} from home".takeIf { homeMs >= 60_000 }).joinToString(", ").ifEmpty { null }

@Composable
private fun ActivityRow(a: ActivityTotal, workMs: Long, selected: Boolean = false, onClick: () -> Unit) = TotalRow(
    Fmt.color(a.colorArgb ?: NO_COLOR), a.activity, Fmt.duration(a.ms), if (a.work) "${a.ms * 100 / workMs.coerceAtLeast(1)}%" else "not work",
    selected = selected, detail = whereWords(a.workplaceMs, a.homeMs), onClick = onClick,
)

/** On Today and Trends: the time EARLY has for each activity. Not there without any. */
@Composable
fun ActivitiesCard(vm: MainViewModel, period: Period, date: LocalDate, onOpen: (String) -> Unit) {
    val time = rememberTracked(vm)
    val rollups by vm.rollups.collectAsState()
    val range = rollups.rangeContaining(date, period)
    val list = remember(time, range, rollups) { time.totals(range.startMs(rollups.days), range.endMs(rollups.days)) }
    if (list.isEmpty()) return
    val workMs = list.filter { it.work }.sumOf { it.ms }
    Card(Modifier.padding(top = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp)) {
            Text("What you worked on", Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("${Fmt.duration(workMs)} in EARLY", color = Quiet, fontSize = 13.sp)
        }
        list.take(6).forEach { a -> ActivityRow(a, workMs) { onOpen(a.activity) } }
        if (list.size > 6) TextButton(onClick = { onOpen(list[0].activity) }, modifier = Modifier.padding(horizontal = 6.dp)) { Text("See all ${list.size}") }
    }
}

/** Time by activity for any day, week, month or year, how one has changed, and each of its entries. */
@Composable
fun ActivitiesScreen(vm: MainViewModel, firstPeriod: Period, firstDay: Long, firstActivity: String, onBack: () -> Unit) {
    val time = rememberTracked(vm)
    val worked by vm.worked.collectAsState()
    val rollups by vm.rollups.collectAsState()
    val today = LocalDate.now(vm.zone)
    var period by rememberSaveable { mutableStateOf(firstPeriod) }
    var day by rememberSaveable { mutableStateOf(firstDay) }
    var picked by rememberSaveable { mutableStateOf(firstActivity) }
    val date = LocalDate.ofEpochDay(day)
    val range = rollups.rangeContaining(date, period)
    val from = range.startMs(rollups.days); val to = range.endMs(rollups.days)
    val list = remember(time, from, to) { time.totals(from, to) }
    val tags = remember(time, from, to) { time.tags(from, to) }
    val workMs = list.filter { it.work }.sumOf { it.ms }
    val firstMs = remember(worked) { worked.tracked.minOfOrNull { it.startMs } }
    val entries = remember(time, from, to, picked) { time.within(from, to).filter { it.activity == picked }.reversed() }
    var shown by remember(from, to, picked) { mutableIntStateOf(20) }
    fun show(d: LocalDate) { day = d.toEpochDay() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
        ScreenTitle("What you worked on")
        PeriodPicker(period, options = Period.entries) { period = it }
        PeriodStepper(rollups, period, date, today, firstMs?.let(rollups.days::date), ::show)

        Card(Modifier.padding(top = 12.dp)) {
            if (list.isEmpty()) Text("EARLY has nothing for this time.", Modifier.padding(14.dp), color = Quiet, fontSize = 14.sp)
            list.forEach { a -> ActivityRow(a, workMs, a.activity == picked) { picked = a.activity } }
            if (list.isNotEmpty()) Text("${Fmt.duration(workMs)} of work, as EARLY has it. Percentages are of that.", Modifier.padding(horizontal = 14.dp, vertical = 6.dp), color = Quiet, fontSize = 12.sp)
        }

        val color = worked.tracked.lastOrNull { it.activity == picked }?.colorArgb ?: NO_COLOR
        Card(Modifier.padding(top = 12.dp)) {
            Column(Modifier.padding(14.dp)) {
                HistoryChart("$picked per ${period.name.lowercase()}, last ${historyCount(period)}", rollups.barsAround(time.history(picked), date, today, period), date, today, period, rollups, Fmt.color(color), firstMs, onPick = ::show)
                Text("Tap a bar to jump to that ${period.name.lowercase()}", Modifier.padding(top = 4.dp), color = Quiet, fontSize = 12.sp)
            }
        }

        if (tags.isNotEmpty()) {
            SectionLabel("Tags in EARLY")
            Card { tags.take(12).forEach { (tag, ms) -> TotalRow(Fmt.color(NO_COLOR), tag, Fmt.duration(ms)) } }
        }

        if (entries.isNotEmpty()) {
            SectionLabel("$picked, each time")
            Card {
                entries.take(shown).forEachIndexed { i, e ->
                    if (i > 0) HorizontalDivider(color = Line)
                    val span = Span(e.startMs, e.endMs)
                    Row(Modifier.fillMaxWidth().clickable { period = Period.DAY; show(rollups.days.date(e.startMs)) }.heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${rollups.days.date(e.startMs).format(DateTimeFormatter.ofPattern("EEE d MMM"))}, ${Fmt.clocks(e.startMs, e.endMs, null, vm.zoneAt(e.startMs))}", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            whereWords(time.atWorkplaceMs(span), time.atHomeMs(span))?.let { Text(it, color = Quiet, fontSize = 12.5.sp) }
                            e.note?.let { Text(it, color = Ink, fontSize = 12.5.sp) }
                            if (e.tags.isNotEmpty()) Text(e.tags.joinToString("  ") { "# $it" }, color = Accent, fontSize = 12.5.sp)
                        }
                        Text(Fmt.duration(span.ms), Modifier.padding(start = 10.dp), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (entries.size > shown) TextButton(onClick = { shown += 40 }, modifier = Modifier.padding(horizontal = 6.dp)) { Text("Show more (${entries.size - shown})") }
            }
        }
        Spacer(Modifier.height(28.dp))
    }
}
