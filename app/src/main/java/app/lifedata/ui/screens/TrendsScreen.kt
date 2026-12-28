package app.lifedata.ui.screens

import app.lifedata.ui.More
import app.lifedata.ui.Less
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.CategoryTotal
import app.lifedata.core.CategoryTree
import app.lifedata.core.HistoryBar
import app.lifedata.core.HomeWork
import app.lifedata.core.Period
import app.lifedata.core.Sleep
import app.lifedata.core.Span
import app.lifedata.data.ShownTime
import app.lifedata.ui.Card
import app.lifedata.ui.Donut
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import app.lifedata.ui.ScreenTitle
import app.lifedata.ui.TotalRow
import app.lifedata.ui.HistoryChart
import app.lifedata.ui.PeriodPicker
import app.lifedata.ui.PeriodStepper
import app.lifedata.ui.barsAround
import app.lifedata.ui.historyCount
import app.lifedata.ui.names
import java.time.LocalDate

@Composable
fun TrendsScreen(vm: MainViewModel, onDrill: (String, Long, Long) -> Unit, onPlaces: () -> Unit, onGroup: (Long) -> Unit, onTags: () -> Unit, onActivity: (String, Long, String) -> Unit) {
    val time by vm.shownTime.collectAsState()
    val entries = time.entries; val rollups = time.rollups
    var period by rememberSaveable { mutableStateOf(Period.WEEK) }
    var comparing by rememberSaveable { mutableStateOf(false) }
    var picked by rememberSaveable { mutableLongStateOf(2L) }
    val today = LocalDate.now(vm.zone)
    val now = System.currentTimeMillis()
    // Null follows today; otherwise a day in the week, month or year being looked back at.
    var lookingAt by rememberSaveable { mutableStateOf<Long?>(null) }
    val date = lookingAt?.let(LocalDate::ofEpochDay) ?: today
    fun show(d: LocalDate) { lookingAt = d.toEpochDay().takeIf { d != today } }
    val names = rollups.names(period, date, today)
    val firstMs = remember(entries) { entries.minOfOrNull { it.startMs } }
    val earliest = firstMs?.let(rollups.days::date)
    val range = rollups.rangeContaining(date, period)
    val matched = rollups.matched(entries, date, period, now)
    val totals = rollups.totals(entries, date, period, upToMs = now, matched = matched)
    val sum = totals.sumOf { it.ms }.coerceAtLeast(1)
    val days = ((minOf(now, range.endMs(rollups.days)) - range.startMs(rollups.days)) / 86_400_000.0).coerceAtLeast(1.0)
    val tree = time.tree
    val fromHome = time.fromHomeMs(range.startMs(rollups.days), minOf(now, range.endMs(rollups.days)))
    val atWork = picked == AT_WORK
    val selectedCat = picked.takeIf { it in tree.byId } ?: 2L
    val bars = rollups.barsAround(entries.filter { tree.isWithin(it.categoryId, selectedCat) && !(atWork && it.categoryId == HomeWork.ID) }, date, today, period)
    val selected = tree.byId[selectedCat]
    val selectedName = if (atWork) "At work" else selected?.name ?: ""

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        ScreenTitle("Trends")
        OutlinedButton(onClick = onPlaces, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(bottom = 10.dp)) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Search, null)
            Text("  Search all places and all-time totals")
        }
        PeriodPicker(period.takeUnless { comparing }, extra = "Compare", onExtra = { comparing = true }) { period = it; comparing = false }
        if (comparing) { CompareView(vm); return@Column }
        PeriodStepper(rollups, period, date, today, earliest, ::show)

        Card(Modifier.padding(top = 12.dp)) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Donut(slices(totals, fromHome), Modifier.size(96.dp), stroke = 14.dp)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Your average day, ${names.during}", color = Quiet, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    totals.firstOrNull { it.ms > 0 }?.let { Text("Most time: ${it.category.name}, ${Fmt.duration((it.ms / days).toLong())} a day", color = Ink, fontSize = 14.sp) }
                    // Per day too, like the line above it. The rows below have the whole change.
                    totals.mapNotNull { t -> t.deltaMs?.let { t.category.name to (it / matched.days).toLong() } }.maxByOrNull { kotlin.math.abs(it.second) }?.takeIf { kotlin.math.abs(it.second) >= 60_000 }?.let { (name, ms) ->
                        Text("Biggest change: $name ${if (ms > 0) "up" else "down"} ${Fmt.duration(ms)} a day on ${names.previous}", color = Ink, fontSize = 14.sp)
                    }
                }
            }
        }

        Card(Modifier.padding(top = 12.dp)) {
            totals.forEach { t ->
                TotalRow(
                    Fmt.color(t.category.colorArgb), t.category.name, Fmt.duration(t.ms), Fmt.delta(t.deltaMs),
                    trailingColor = deltaColor(t.deltaMs),
                    selected = t.category.id == selectedCat && !atWork, detail = fromHomeWords(t.category.id, t.ms, fromHome), onClick = { picked = t.category.id },
                )
                if (splitWork(t.category.id, t.ms, fromHome)) {
                    val home = matched.change(entries.filter { it.categoryId == HomeWork.ID }.map { Span(it.startMs, it.endMs) })
                    val there = t.deltaMs?.let { d -> home?.let { d - it } }
                    TotalRow(Fmt.color(t.category.colorArgb), "At work", Fmt.duration(t.ms - fromHome), Fmt.delta(there), trailingColor = deltaColor(there), selected = atWork, part = true, onClick = { picked = AT_WORK })
                    TotalRow(Fmt.color(HomeWork.NODE.colorArgb), "From home", Fmt.duration(fromHome), Fmt.delta(home), trailingColor = deltaColor(home), selected = selectedCat == HomeWork.ID, part = true, onClick = { picked = HomeWork.ID })
                }
            }
            Text(matched.words(names, Fmt::duration), Modifier.padding(horizontal = 14.dp, vertical = 6.dp), color = Quiet, fontSize = 12.sp)
        }

        Card(Modifier.padding(top = 12.dp)) {
            Column(Modifier.padding(14.dp)) {
                HistoryChart("$selectedName per ${period.name.lowercase()}, last ${historyCount(period)}", bars, date, today, period, rollups,
                    Fmt.color(selected?.colorArgb ?: 0xFF9AA0A6), firstMs, onPick = ::show)
                Text("Tap a bar to jump to that ${period.name.lowercase()}", Modifier.padding(top = 4.dp), color = Quiet, fontSize = 12.sp)
            }
        }

        ActivitiesCard(vm, period, date) { onActivity(period.name, date.toEpochDay(), it) }
        if (time.asleep.isNotEmpty()) SleepCard(time, date, today, period, ::show)

        if (selectedCat != Sleep.ID) OutlinedButton(
            onClick = { onDrill(period.name, date.toEpochDay(), selectedCat) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 12.dp),
        ) { Text("Drill into ${selected?.name ?: "category"}: groups, places, visits") }
        selected?.takeIf { it.id != Sleep.ID && it.id != HomeWork.ID }?.let { androidx.compose.material3.TextButton(onClick = { onGroup(it.id) }, modifier = Modifier.fillMaxWidth()) { Text("Change ${it.name}: its name, colour or places") } }

        OutlinedButton(onClick = onTags, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(bottom = 4.dp)) { Text("Tags: time by person, project or holiday") }
        TravelCard(vm, period, date)
        GoalsCard(vm)
        androidx.compose.foundation.layout.Spacer(Modifier.height(24.dp))
    }
}

/** The usual night, wherever it was slept, period by period. */
@Composable
private fun SleepCard(time: ShownTime, date: LocalDate, today: LocalDate, period: Period, onPick: (LocalDate) -> Unit) {
    val rollups = time.rollups
    val nights = remember(time) { Sleep.byDay(time.asleep, rollups.days) }
    val bars = rollups.barsAround(emptyList(), date, today, period).map { b ->
        HistoryBar(b.range, Sleep.average(nights, b.range) ?: 0, nights.keys.count { it >= b.range.start && it < b.range.endExclusive })
    }
    val range = rollups.rangeContaining(date, period)
    val here = Sleep.average(nights, range); val before = Sleep.average(nights, rollups.previous(range, period))
    val names = rollups.names(period, date, today)
    Card(Modifier.padding(top = 12.dp)) {
        Column(Modifier.padding(14.dp)) {
            HistoryChart("Asleep, average night", bars, date, today, period, rollups, Fmt.color(Sleep.NODE.colorArgb), time.asleep.first().startMs, onPick = onPick)
            Row(Modifier.padding(top = 8.dp)) {
                Text("${if (names.isCurrent) names.ago else names.title}: ${here?.let(Fmt::duration) ?: "nothing recorded"}", Modifier.weight(1f), color = Ink, fontSize = 14.sp)
                if (here != null && before != null) Text(Fmt.delta(here - before), color = deltaColor(here - before), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            Text("Every night sleep was recorded, at home or away", color = Quiet, fontSize = 12.sp)
        }
    }
}

/** Picks out work at the workplace in Trends. It's what's left of Work without From home, not a group. */
private const val AT_WORK = -3L

/** Whether Work is shown in two parts below it: some of each. */
internal fun splitWork(categoryId: Long, ms: Long, fromHomeMs: Long) = categoryId == CategoryTree.WORK_ID && fromHomeMs >= 60_000 && ms - fromHomeMs >= 60_000

/** For the ring: Work at the workplace and from home in their own colours. */
internal fun slices(totals: List<CategoryTotal>, fromHomeMs: Long): List<Pair<Color, Float>> = totals.filter { it.ms > 0 }.flatMap { t ->
    if (t.category.id != CategoryTree.WORK_ID || fromHomeMs < 60_000) listOf(Fmt.color(t.category.colorArgb) to t.ms.toFloat())
    else listOf(Fmt.color(t.category.colorArgb) to (t.ms - fromHomeMs).coerceAtLeast(0).toFloat(), Fmt.color(HomeWork.NODE.colorArgb) to fromHomeMs.toFloat())
}

/** Under Work when all of it was from home. With some of each, it's shown in two parts instead. */
internal fun fromHomeWords(categoryId: Long, ms: Long, fromHomeMs: Long): String? = when {
    categoryId != CategoryTree.WORK_ID || fromHomeMs < 60_000 -> null
    ms - fromHomeMs < 60_000 -> "All of it from home"
    else -> null
}

internal fun deltaColor(ms: Long?) = if (ms == null) Quiet else if (ms >= 0) More else Less
