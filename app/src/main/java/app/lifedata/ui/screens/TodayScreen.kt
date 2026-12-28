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
import app.lifedata.core.CategoryTree
import app.lifedata.core.HomeWork
import app.lifedata.core.Period
import app.lifedata.core.Sleep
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
fun TodayScreen(vm: MainViewModel, onCategory: (Long) -> Unit, onPlace: (Long) -> Unit, onActivity: (LocalDate, String) -> Unit) {
    val day by vm.day.collectAsState()
    val time by vm.shownTime.collectAsState()
    val visits by vm.dayVisits.collectAsState()
    val trips by vm.dayTrips.collectAsState()
    val places by vm.places.collectAsState()
    val isToday = day == LocalDate.now(vm.zone)
    val now = System.currentTimeMillis()
    val totals = time.rollups.totals(time.entries, day, Period.DAY, upToMs = if (isToday) now else null).filter { it.ms > 0 }
    val sleptMs = totals.firstOrNull { it.category.id == Sleep.ID }?.ms ?: 0
    val fromHome = time.fromHomeMs(vm.startOf(day), minOf(now, vm.startOf(day.plusDays(1))))
    val dayTotal = totals.sumOf { it.ms }.coerceAtLeast(1)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        app.lifedata.ui.DayHeader(null, day, LocalDate.now(vm.zone)) { vm.day.value = it }
        if (isToday) app.lifedata.ui.PausedBanner(vm)
        DaySummary(vm, day)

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
                Donut(slices(totals, fromHome), Modifier.size(220.dp))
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
                    "${t.ms * 100 / dayTotal}%",
                    detail = when {
                        t.category.id == Sleep.ID -> Sleep.edges(time.asleep, time.rollups.days, day).let { (woke, slept) ->
                            listOfNotNull(woke?.let { "to " + Fmt.clock(it, vm.zoneAt(it)) }, slept?.let { "from " + Fmt.clock(it, vm.zoneAt(it)) }).joinToString(", ").replaceFirstChar { it.uppercase() }.ifEmpty { null }
                        }
                        t.category.id == CategoryTree.HOME_ID && (sleptMs > 0 || fromHome > 0) ->
                            listOfNotNull("awake".takeIf { sleptMs > 0 }, "not working".takeIf { fromHome > 0 }).joinToString(" and ").replaceFirstChar { it.uppercase() } + ". All your time at home, ${Fmt.duration(t.ms + sleptMs + fromHome)}"
                        else -> fromHomeWords(t.category.id, t.ms, fromHome)
                    },
                    onClick = if (t.category.id == Sleep.ID) null else ({ onCategory(t.category.id) }))
                if (splitWork(t.category.id, t.ms, fromHome)) {
                    TotalRow(Fmt.color(t.category.colorArgb), "At work", Fmt.duration(t.ms - fromHome), "${(t.ms - fromHome) * 100 / dayTotal}%", part = true, onClick = { onCategory(t.category.id) })
                    TotalRow(Fmt.color(HomeWork.NODE.colorArgb), "From home", Fmt.duration(fromHome), "${fromHome * 100 / dayTotal}%", part = true, onClick = { onCategory(HomeWork.ID) })
                }
            }
        }
        HomeWorkCard(vm, day)
        ActivitiesCard(vm, Period.DAY, day) { onActivity(day, it) }
        app.lifedata.connect.DayHappenings(vm.startOf(day), minOf(vm.startOf(day.plusDays(1)), now))
        OnThisDayCard(vm, day) { vm.day.value = it }
        Row(Modifier.padding(vertical = 16.dp), horizontalArrangement = Arrangement.Center) {}
    }
}
