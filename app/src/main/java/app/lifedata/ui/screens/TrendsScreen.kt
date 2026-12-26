package app.lifedata.ui.screens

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
import app.lifedata.core.Period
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
fun TrendsScreen(vm: MainViewModel, onDrill: (String, Long, Long) -> Unit, onPlaces: () -> Unit, onGroup: (Long) -> Unit) {
    val entries by vm.entries.collectAsState()
    val rollups by vm.rollups.collectAsState()
    var period by rememberSaveable { mutableStateOf(Period.WEEK) }
    var selectedCat by rememberSaveable { mutableLongStateOf(2L) }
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
    val totals = rollups.totals(entries, date, period, upToMs = now)
    val sum = totals.sumOf { it.ms }.coerceAtLeast(1)
    val days = ((minOf(now, range.endMs(rollups.days)) - range.startMs(rollups.days)) / 86_400_000.0).coerceAtLeast(1.0)
    val tree by vm.tree.collectAsState()
    val bars = rollups.barsAround(entries.filter { tree.isWithin(it.categoryId, selectedCat) }, date, today, period)
    val selected = tree.byId[selectedCat]

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        ScreenTitle("Trends")
        OutlinedButton(onClick = onPlaces, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(bottom = 10.dp)) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Search, null)
            Text("  Search all places and all-time totals")
        }
        PeriodPicker(period) { period = it }
        PeriodStepper(rollups, period, date, today, earliest, ::show)

        Card(Modifier.padding(top = 12.dp)) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Donut(totals.filter { it.ms > 0 }.map { Fmt.color(it.category.colorArgb) to it.ms.toFloat() }, Modifier.size(96.dp), stroke = 14.dp)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Your average day, ${names.during}", color = Quiet, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    totals.firstOrNull { it.ms > 0 }?.let { Text("Most time: ${it.category.name}, ${Fmt.duration((it.ms / days).toLong())} a day", color = Ink, fontSize = 14.sp) }
                    totals.filter { it.previousMs > 0 || it.ms > 0 }.maxByOrNull { kotlin.math.abs(it.deltaMs) }?.takeIf { it.deltaMs != 0L }?.let {
                        Text("Biggest change: ${it.category.name} ${if (it.deltaMs > 0) "up" else "down"} ${Fmt.duration(it.deltaMs)} on ${names.previous}", color = Ink, fontSize = 14.sp)
                    }
                }
            }
        }

        Card(Modifier.padding(top = 12.dp)) {
            totals.forEach { t ->
                TotalRow(
                    Fmt.color(t.category.colorArgb), t.category.name, Fmt.duration(t.ms), Fmt.delta(t.deltaMs),
                    trailingColor = if (t.deltaMs >= 0) Color(0xFF1D6FB8) else Color(0xFFB5531A),
                    selected = t.category.id == selectedCat, onClick = { selectedCat = t.category.id },
                )
            }
            Text("Compared with ${names.comparedWith}", Modifier.padding(horizontal = 14.dp, vertical = 6.dp), color = Quiet, fontSize = 12.sp)
        }

        Card(Modifier.padding(top = 12.dp)) {
            Column(Modifier.padding(14.dp)) {
                HistoryChart("${selected?.name ?: ""} per ${period.name.lowercase()}, last ${historyCount(period)}", bars, date, today, period, rollups,
                    Fmt.color(selected?.colorArgb ?: 0xFF9AA0A6), firstMs, onPick = ::show)
                Text("Tap a bar to jump to that ${period.name.lowercase()}", Modifier.padding(top = 4.dp), color = Quiet, fontSize = 12.sp)
            }
        }

        OutlinedButton(
            onClick = { onDrill(period.name, date.toEpochDay(), selectedCat) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 12.dp),
        ) { Text("Drill into ${selected?.name ?: "category"}: groups, places, visits") }
        selected?.let { androidx.compose.material3.TextButton(onClick = { onGroup(it.id) }, modifier = Modifier.fillMaxWidth()) { Text("Change ${it.name}: its name, colour or places") } }

        TravelCard(vm, period, date)
        GoalsCard(vm)
        androidx.compose.foundation.layout.Spacer(Modifier.height(24.dp))
    }
}
