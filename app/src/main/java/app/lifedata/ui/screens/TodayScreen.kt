package app.lifedata.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.lifedata.ui.TotalRow
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun TodayScreen(vm: MainViewModel, onCategory: (Long) -> Unit, onPlace: (Long) -> Unit) {
    val day by vm.day.collectAsState()
    val entries by vm.entries.collectAsState()
    val rollups by vm.rollups.collectAsState()
    val visits by vm.dayVisits.collectAsState()
    val trips by vm.dayTrips.collectAsState()
    val places by vm.places.collectAsState()
    val isToday = day == LocalDate.now(vm.zone)
    val now = System.currentTimeMillis()
    val totals = rollups.totals(entries, day, Period.DAY, upToMs = if (isToday) now else null).filter { it.ms > 0 }
    val dayTotal = totals.sumOf { it.ms }.coerceAtLeast(1)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 12.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text(day.format(DateTimeFormatter.ofPattern("EEEE d MMMM")), color = Quiet, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text(if (isToday) "Today" else day.format(DateTimeFormatter.ofPattern("EEEE")), color = Ink, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = { vm.day.value = day.minusDays(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous day") }
            IconButton(onClick = { if (!isToday) vm.day.value = day.plusDays(1) }, enabled = !isToday) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next day") }
        }

        val current = visits.lastOrNull()?.takeIf { isToday && now - it.endMs < 30 * 60_000L }
        current?.let { v ->
            val p = places.firstOrNull { it.id == v.placeId }
            Card(Modifier.padding(bottom = 12.dp)) {
                TotalRow(Fmt.color(vm.tree.value.byId[vm.categoryOf(v)]?.colorArgb ?: 0xFF9AA0A6), "Now: ${p?.name ?: "a place"}",
                    "since " + Fmt.clock(v.startMs, vm.zone), onClick = { onPlace(v.placeId) })
            }
        }

        Card {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                Donut(totals.map { Fmt.color(it.category.colorArgb) to it.ms.toFloat() }, Modifier.size(220.dp))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val placeCount = visits.map { it.placeId }.distinct().size
                    Text("$placeCount places", color = Ink, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text("${trips.size} trips, ${Fmt.distance(trips.sumOf { it.distanceM })}", color = Quiet, fontSize = 13.sp)
                }
            }
            if (totals.isEmpty()) {
                Text("Nothing recorded for this day yet.", Modifier.padding(16.dp), color = Quiet)
            }
            totals.forEach { t ->
                TotalRow(Fmt.color(t.category.colorArgb), t.category.name, Fmt.duration(t.ms),
                    "${t.ms * 100 / dayTotal}%", onClick = { onCategory(t.category.id) })
            }
        }
        Row(Modifier.padding(vertical = 16.dp), horizontalArrangement = Arrangement.Center) {}
    }
}
