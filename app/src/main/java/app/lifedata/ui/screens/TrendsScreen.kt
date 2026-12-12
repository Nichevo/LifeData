package app.lifedata.ui.screens

import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun TrendsScreen(vm: MainViewModel, onDrill: (String, Long, Long) -> Unit, onPlaces: () -> Unit) {
    val entries by vm.entries.collectAsState()
    val rollups by vm.rollups.collectAsState()
    var period by rememberSaveable { mutableStateOf(Period.WEEK) }
    var selectedCat by rememberSaveable { mutableLongStateOf(2L) }
    val today = LocalDate.now(vm.zone)
    val now = System.currentTimeMillis()
    val range = rollups.rangeContaining(today, period)
    val totals = rollups.totals(entries, today, period, upToMs = now)
    val sum = totals.sumOf { it.ms }.coerceAtLeast(1)
    val days = ((minOf(now, range.endMs(vm.zone)) - range.startMs(vm.zone)) / 86_400_000.0).coerceAtLeast(1.0)
    val prevName = when (period) { Period.WEEK -> "last week"; Period.MONTH -> "last month"; Period.YEAR -> "last year"; else -> "yesterday" }
    val historyCount = if (period == Period.YEAR) 6 else 12
    val history = rollups.history(entries, today, period, selectedCat, historyCount)
    val selected = vm.tree.value.byId[selectedCat]

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        ScreenTitle("Trends", "${range.start.format(DateTimeFormatter.ofPattern("d MMM"))} to ${range.endExclusive.minusDays(1).format(DateTimeFormatter.ofPattern("d MMM yyyy"))}")
        OutlinedButton(onClick = onPlaces, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(bottom = 10.dp)) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Search, null)
            Text("  Search all places and all-time totals")
        }
        val options = listOf(Period.WEEK to "Week", Period.MONTH to "Month", Period.YEAR to "Year")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, (p, label) ->
                SegmentedButton(selected = period == p, onClick = { period = p }, shape = SegmentedButtonDefaults.itemShape(i, options.size)) { Text(label) }
            }
        }

        Card(Modifier.padding(top = 12.dp)) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Donut(totals.filter { it.ms > 0 }.map { Fmt.color(it.category.colorArgb) to it.ms.toFloat() }, Modifier.size(96.dp), stroke = 14.dp)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Your average day, this ${period.name.lowercase()}", color = Quiet, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    totals.firstOrNull { it.ms > 0 }?.let { Text("Most time: ${it.category.name}, ${Fmt.duration((it.ms / days).toLong())} a day", color = Ink, fontSize = 14.sp) }
                    totals.filter { it.previousMs > 0 || it.ms > 0 }.maxByOrNull { kotlin.math.abs(it.deltaMs) }?.takeIf { it.deltaMs != 0L }?.let {
                        Text("Biggest change: ${it.category.name} ${if (it.deltaMs > 0) "up" else "down"} ${Fmt.duration(it.deltaMs)} on $prevName", color = Ink, fontSize = 14.sp)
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
            Text("Compared with the same point $prevName", Modifier.padding(horizontal = 14.dp, vertical = 6.dp), color = Quiet, fontSize = 12.sp)
        }

        Card(Modifier.padding(top = 12.dp)) {
            Column(Modifier.padding(14.dp)) {
                val avg = history.map { it.second }.average().toLong()
                Row(Modifier.fillMaxWidth()) {
                    Text("${selected?.name ?: ""} per ${period.name.lowercase()}, last $historyCount", Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("Average ${Fmt.duration(avg)}", color = Quiet, fontSize = 12.sp)
                }
                val color = Fmt.color(selected?.colorArgb ?: 0xFF9AA0A6)
                val max = (history.maxOfOrNull { it.second } ?: 0L).coerceAtLeast(1L)
                Canvas(Modifier.fillMaxWidth().height(100.dp).padding(top = 8.dp)) {
                    val gap = 5.dp.toPx()
                    val w = (size.width - gap * (history.size - 1)) / history.size
                    history.forEachIndexed { i, (_, v) ->
                        val h = size.height * v / max
                        drawRoundRect(
                            color.copy(alpha = if (i == history.lastIndex) 1f else 0.4f),
                            topLeft = Offset(i * (w + gap), size.height - h), size = Size(w, h), cornerRadius = CornerRadius(4.dp.toPx()),
                        )
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    val fmt = if (period == Period.YEAR) "yyyy" else if (period == Period.MONTH) "MMM yy" else "d MMM"
                    Text(history.first().first.start.format(DateTimeFormatter.ofPattern(fmt)), Modifier.weight(1f), color = Quiet, fontSize = 11.sp)
                    Text("This ${period.name.lowercase()}", color = Quiet, fontSize = 11.sp)
                }
            }
        }

        OutlinedButton(
            onClick = { onDrill(period.name, today.toEpochDay(), selectedCat) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 12.dp),
        ) { Text("Drill into ${selected?.name ?: "category"}: groups, places, visits") }

        TravelCard(vm, period)
        GoalsCard(vm)
        androidx.compose.foundation.layout.Spacer(Modifier.height(24.dp))
    }
}
