package app.lifedata.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.DayGlance
import app.lifedata.core.InsightEngine
import app.lifedata.core.OnThisDay
import app.lifedata.processing.DayWeather
import app.lifedata.processing.Weather
import app.lifedata.ui.Card
import app.lifedata.ui.DayMap
import app.lifedata.ui.DayRecord
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.MapPin
import app.lifedata.ui.PhotoStrip
import app.lifedata.ui.Quiet
import app.lifedata.ui.SectionLabel
import app.lifedata.ui.rememberPhotos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** The weather where you spent most of [day], or null while loading, offline or unknown. */
@Composable
fun rememberWeather(vm: MainViewModel, day: LocalDate): DayWeather? {
    val context = LocalContext.current
    val weather by produceState<DayWeather?>(null, day) {
        value = null
        value = vm.whereOn(day)?.let { (lat, lon) -> Weather.on(context, day, lat, lon) }
    }
    return weather
}

/** Under the date on Today: the weather, then the day in one line. */
@Composable
fun DaySummary(vm: MainViewModel, day: LocalDate) {
    val entries by vm.entries.collectAsState()
    val trips by vm.trips.collectAsState()
    val places by vm.places.collectAsState()
    val counted by vm.counted.collectAsState()
    val days by vm.days.collectAsState()
    val headline by produceState<String?>(null, day, entries, trips, places, counted, days) {
        value = withContext(Dispatchers.Default) {
            DayGlance(entries, trips, places.associate { it.id to it.name }, counted.tree, days, System.currentTimeMillis(), counted.entries).headline(day)
        }
    }
    val weather = rememberWeather(vm, day)
    if (weather == null && headline == null) return
    Column(Modifier.padding(bottom = 12.dp)) {
        weather?.let { Text(it.long, color = Ink, fontSize = 14.sp) }
        headline?.let { Text(it, color = Quiet, fontSize = 14.sp) }
    }
}

/** At the bottom of Today: the same date in earlier years, one year at a time. */
@Composable
fun OnThisDayCard(vm: MainViewModel, day: LocalDate, onOpenDay: (LocalDate) -> Unit) {
    val entries by vm.entries.collectAsState()
    val places by vm.places.collectAsState()
    val tree by vm.tree.collectAsState()
    // The entry list is refreshed every minute; earlier years only change when something is added or edited.
    val days by vm.days.collectAsState()
    val past by produceState<List<OnThisDay>>(emptyList(), day, entries.size, places, tree, days) {
        value = withContext(Dispatchers.Default) {
            InsightEngine(entries, places.associate { it.id to it.name }, places.associate { it.id to it.city }, tree, days, System.currentTimeMillis()).onThisDay(day)
        }
    }
    if (past.isEmpty()) return
    var picked by remember(day) { mutableStateOf<Int?>(null) }
    val shown = past.firstOrNull { it.yearsAgo == picked } ?: past.first()

    SectionLabel("On this day")
    Card {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            past.forEach { o ->
                FilterChip(selected = o == shown, onClick = { picked = o.yearsAgo }, label = { Text(if (o.yearsAgo == 1) "1 year ago" else "${o.yearsAgo} years") })
            }
        }
        PastDay(vm, shown, onOpenDay)
    }
}

@Composable
private fun PastDay(vm: MainViewModel, o: OnThisDay, onOpenDay: (LocalDate) -> Unit) {
    val places by vm.places.collectAsState()
    val tree by vm.tree.collectAsState()
    val record by produceState<DayRecord?>(null, o.date) { value = null; value = vm.dayRecord(o.date) }
    val weather = rememberWeather(vm, o.date)
    val (photos, askPhotos) = rememberPhotos(vm.startOf(o.date), vm.startOf(o.date.plusDays(1)))

    Column(Modifier.padding(horizontal = 14.dp)) {
        Row(Modifier.fillMaxWidth().clickable { onOpenDay(o.date) }.padding(vertical = 6.dp)) {
            Text(o.date.format(DateTimeFormatter.ofPattern("EEEE d MMM yyyy")), Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            weather?.let { Text(it.short, color = Quiet, fontSize = 14.sp) }
        }
        record?.let { r ->
            val pins = r.visits.mapNotNull { v ->
                places.firstOrNull { it.id == v.placeId }?.let { p -> MapPin(p.lat, p.lon, tree.byId[vm.categoryOf(v)]?.colorArgb ?: 0xFF9AA0A6) }
            }
            if (pins.isNotEmpty()) DayMap(
                route = emptyList(),
                routes = r.trips.map { t ->
                    t.track(r.points).filter { it.accuracyM <= 100 }.map { it.lat to it.lon } to modeColor(modeOf(t.mode))
                },
                pins = pins,
                modifier = Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(12.dp)),
                interactive = false,
                fitKey = o.date,
            )
        }
        Text(o.lines.joinToString(" · ").replaceFirstChar { it.uppercase() }, Modifier.padding(top = 8.dp), color = Ink, fontSize = 14.sp)
        if (askPhotos != null) TextButton(onClick = askPhotos) { Text("Show photos I took") }
        else photos?.takeIf { it.isNotEmpty() }?.let { PhotoStrip(it, height = 90) }
        TextButton(onClick = { onOpenDay(o.date) }) { Text("Open day") }
    }
}
