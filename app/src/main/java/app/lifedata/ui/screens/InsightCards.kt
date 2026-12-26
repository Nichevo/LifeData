package app.lifedata.ui.screens

import app.lifedata.ui.Good
import app.lifedata.ui.Track
import app.lifedata.ui.More
import app.lifedata.ui.Less
import app.lifedata.ui.Danger
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.Goal
import app.lifedata.core.GoalKind
import app.lifedata.core.GoalProgress
import app.lifedata.core.Goals
import app.lifedata.core.Period
import app.lifedata.core.TravelMode
import app.lifedata.core.TravelStats
import app.lifedata.summary.SummaryWorker
import app.lifedata.ui.Card
import app.lifedata.ui.CategoryPickerDialog
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import app.lifedata.ui.SectionLabel
import app.lifedata.ui.names
import java.time.LocalDate

fun modeName(m: TravelMode) = when (m) {
    TravelMode.WALKING -> "Walking"; TravelMode.RUNNING -> "Running"; TravelMode.CYCLING -> "Cycling"
    TravelMode.DRIVING -> "Driving"; TravelMode.BUS -> "Bus"; TravelMode.TRAIN -> "Train"
    TravelMode.FLYING -> "Flying"; TravelMode.BOAT -> "Boat"; TravelMode.STILL -> "Still"; TravelMode.UNKNOWN -> "Other travel"
}

/** Each way of travelling has its own colour on the timeline and maps. */
fun modeColor(m: TravelMode): Long = when (m) {
    TravelMode.WALKING -> 0xFF2E9E5B; TravelMode.RUNNING -> 0xFFE0662E; TravelMode.CYCLING -> 0xFF8E44AD
    TravelMode.DRIVING -> 0xFF5B6B7F; TravelMode.BUS -> 0xFFC9A227; TravelMode.TRAIN -> 0xFFB03A48
    TravelMode.FLYING -> 0xFF2D8FD5; TravelMode.BOAT -> 0xFF1F6FA8; TravelMode.STILL, TravelMode.UNKNOWN -> 0xFF1F9A8A
}

fun modeOf(name: String): TravelMode = TravelMode.entries.firstOrNull { it.name == name } ?: TravelMode.UNKNOWN

/** Words for a goal, e.g. "Exercise: 3 visits" or "Driving: at most 100 km". */
fun goalLabel(g: Goal, catName: String?): String {
    val what = if (g.kind == GoalKind.DISTANCE) g.mode?.let(::modeName) ?: "Any travel" else catName ?: "?"
    val n = if (g.target % 1.0 == 0.0) "%.0f".format(g.target) else "%.1f".format(g.target)
    val unit = when (g.kind) { GoalKind.TIME -> "h"; GoalKind.VISITS -> " visits"; GoalKind.DISTANCE -> " km" }
    return "$what: ${if (g.atMost) "at most " else ""}$n$unit a week"
}

fun weekProgress(vm: MainViewModel, goals: List<Goal>, date: LocalDate = LocalDate.now(vm.zone)): List<GoalProgress> {
    val r = vm.rollups.value.rangeContaining(date, Period.WEEK)
    val range = vm.rollups.value.days.let { r.startMs(it) to r.endMs(it) }
    val counted = vm.counted.value
    return goals.map { Goals.progress(it, vm.entries.value, vm.trips.value, counted.tree, range, counted.entries) }
}

@Composable
fun GoalsCard(vm: MainViewModel) {
    val goals by vm.goals.collectAsState()
    val tree by vm.tree.collectAsState()
    vm.entries.collectAsState().value; vm.counted.collectAsState().value; vm.trips.collectAsState().value // recompose when data changes
    var adding by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var summaryOn by remember { mutableStateOf(SummaryWorker.enabled(context)) }
    var recapOn by remember { mutableStateOf(SummaryWorker.recapEnabled(context)) }

    SectionLabel("Goals this week")
    Card {
        if (goals.isEmpty()) Text("Set weekly targets, like 3 gym visits or 15 km walked.", Modifier.padding(14.dp), color = Quiet, fontSize = 14.sp)
        weekProgress(vm, goals).forEach { p ->
            val g = p.goal
            val color = if (g.kind == GoalKind.DISTANCE) Fmt.color(0xFF1F9A8A) else Fmt.color(g.categoryId?.let { tree.byId[it]?.colorArgb } ?: 0xFF9AA0A6)
            val valueText = when (g.kind) {
                GoalKind.TIME -> Fmt.duration((p.value * 3_600_000).toLong())
                GoalKind.VISITS -> "%.0f".format(p.value)
                GoalKind.DISTANCE -> "%.1f km".format(p.value)
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(goalLabel(g, g.categoryId?.let { tree.byId[it]?.name }), Modifier.weight(1f), color = Ink, fontSize = 14.sp)
                    Text(valueText + if (p.met) "  ✓" else "", color = if (p.met) Good else Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = { vm.io { vm.repo.deleteGoal(g.id) } }) { Text("Remove", fontSize = 12.sp) }
                }
                Box(Modifier.fillMaxWidth().height(8.dp).background(Track, RoundedCornerShape(4.dp))) {
                    val barColor = if (g.atMost && !p.met) Danger else color
                    Box(Modifier.fillMaxWidth(p.fraction.toFloat()).height(8.dp).background(barColor, RoundedCornerShape(4.dp)))
                }
            }
        }
        TextButton(onClick = { adding = true }, modifier = Modifier.padding(horizontal = 6.dp)) { Text("+ Add a goal") }
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Sunday summary", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text("A notification on Sunday evening with your week, goals and travel", color = Quiet, fontSize = 12.5.sp)
            }
            Switch(summaryOn, { summaryOn = it; SummaryWorker.setEnabled(context, it) })
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Monthly recap", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text("A notification on the 1st, with last month to look through", color = Quiet, fontSize = 12.5.sp)
            }
            Switch(recapOn, { recapOn = it; SummaryWorker.setRecapEnabled(context, it) })
        }
    }
    if (adding) AddGoalDialog(vm, onDone = { adding = false })
}

@Composable
private fun AddGoalDialog(vm: MainViewModel, onDone: () -> Unit) {
    val tree by vm.tree.collectAsState()
    var kind by remember { mutableStateOf(GoalKind.VISITS) }
    var catId by remember { mutableStateOf<Long?>(4L) }
    var mode by remember { mutableStateOf<TravelMode?>(TravelMode.WALKING) }
    var target by remember { mutableStateOf("3") }
    var atMost by remember { mutableStateOf(false) }
    var pickingCat by remember { mutableStateOf(false) }
    val t = target.replace(',', '.').toDoubleOrNull()

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("New weekly goal") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(GoalKind.VISITS to "Visits", GoalKind.TIME to "Time", GoalKind.DISTANCE to "Distance").forEach { (k, l) ->
                        FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(l) })
                    }
                }
                if (kind == GoalKind.DISTANCE) {
                    Text("Travel type", color = Quiet, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(TravelMode.WALKING, TravelMode.CYCLING, TravelMode.DRIVING, null).forEach { m ->
                            FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m?.let(::modeName) ?: "Any") })
                        }
                    }
                } else {
                    Text("Category", color = Quiet, fontSize = 12.sp)
                    Text(catId?.let { tree.path(it).joinToString(" › ") { n -> n.name } } ?: "Pick one",
                        Modifier.fillMaxWidth().clickable { pickingCat = true }.padding(vertical = 10.dp), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                OutlinedTextField(
                    target, { target = it }, singleLine = true,
                    label = { Text(when (kind) { GoalKind.TIME -> "Hours a week"; GoalKind.VISITS -> "Visits a week"; GoalKind.DISTANCE -> "Km a week" }) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("It's a limit (stay under it)", Modifier.weight(1f), fontSize = 14.sp)
                    Switch(atMost, { atMost = it })
                }
            }
        },
        confirmButton = {
            TextButton(enabled = t != null && t > 0 && (kind == GoalKind.DISTANCE || catId != null), onClick = {
                vm.io { vm.repo.addGoal(Goal(0, kind, t!!, if (kind == GoalKind.DISTANCE) null else catId, if (kind == GoalKind.DISTANCE) mode else null, atMost)) }
                onDone()
            }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
    if (pickingCat) CategoryPickerDialog(tree, "Goal for which category?", onPick = { catId = it.id; pickingCat = false }, onDismiss = { pickingCat = false })
}

@Composable
fun TravelCard(vm: MainViewModel, period: Period, date: LocalDate) {
    val trips by vm.trips.collectAsState()
    val entries by vm.entries.collectAsState()
    val places by vm.places.collectAsState()
    val rollups by vm.rollups.collectAsState()
    val today = LocalDate.now(vm.zone)
    val now = System.currentTimeMillis()
    val names = rollups.names(period, date, today)
    val cur = rollups.rangeContaining(date, period)
    val prev = rollups.previous(cur, period)
    val curEnd = minOf(now, cur.endMs(rollups.days))
    val prevEnd = if (names.isCurrent) prev.startMs(rollups.days) + curEnd - cur.startMs(rollups.days) else prev.endMs(rollups.days)
    val modes = TravelStats.byMode(trips, cur.startMs(rollups.days) to curEnd, prev.startMs(rollups.days) to prevEnd, rollups.matched(entries, date, period, now))
    val placeIds = entries.filter { it.placeId != null && it.endMs > cur.startMs(rollups.days) && it.startMs < curEnd }.map { it.placeId!! }.toSet()
    val visited = places.filter { it.id in placeIds }
    val towns = visited.mapNotNull { it.city?.takeIf { c -> c.isNotBlank() } }.toSet()
    val countries = visited.mapNotNull { it.country?.takeIf { c -> c.isNotBlank() } }.toSet()
    val longest = trips.filter { it.startMs >= cur.startMs(rollups.days) && it.startMs < curEnd }.maxByOrNull { it.distanceM }

    SectionLabel("Travel ${names.during}")
    Card {
        if (modes.isEmpty()) Text("No trips recorded yet.", Modifier.padding(14.dp), color = Quiet)
        modes.forEach { m ->
            val diff = m.deltaM?.div(1000)
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(modeName(m.mode), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text("${m.trips} trips · ${Fmt.duration(m.ms)}", color = Quiet, fontSize = 12.sp)
                }
                Text(Fmt.distance(m.distanceM), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (diff == null) "–" else if (kotlin.math.abs(diff) < 0.5) "same" else (if (diff > 0) "▲ " else "▼ ") + "%.0f km".format(kotlin.math.abs(diff)),
                    Modifier.padding(start = 10.dp), color = if (diff == null) Quiet else if (diff >= 0) More else Less, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                )
            }
        }
        val extra = buildList {
            if (towns.isNotEmpty()) add("${towns.size} ${if (towns.size == 1) "town" else "towns and cities"}")
            if (countries.size > 1) add("${countries.size} countries")
            longest?.let { add("longest trip ${Fmt.distance(it.distanceM)}") }
        }
        if (extra.isNotEmpty()) Text(extra.joinToString(" · ").replaceFirstChar { it.uppercase() }, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), color = Quiet, fontSize = 13.sp)
        if (towns.isNotEmpty()) Text(towns.sorted().joinToString(", "), Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp), color = Ink, fontSize = 13.sp)
        Text("Change compared with ${names.comparedWith}, over the hours recorded in both", Modifier.padding(horizontal = 14.dp, vertical = 6.dp), color = Quiet, fontSize = 12.sp)
    }
}
