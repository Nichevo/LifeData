package app.lifedata.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.HomeWork
import app.lifedata.core.HomeWorkDay
import app.lifedata.core.WorkHours
import app.lifedata.ui.Accent
import app.lifedata.ui.Card
import app.lifedata.ui.Danger
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.Line
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import app.lifedata.ui.ScreenTitle
import app.lifedata.ui.SectionLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val dateFmt = DateTimeFormatter.ofPattern("EEE d MMMM")
private val timeFmt = DateTimeFormatter.ofPattern("h:mm a")
private fun clock(min: Int) = HomeWork.time(min).format(timeFmt).lowercase()
private fun hours(startMin: Int, endMin: Int) = "${clock(startMin)} to ${clock(endMin)}"
private fun nameOf(d: LocalDate, today: LocalDate) = if (d.year == today.year) d.format(dateFmt) else d.format(dateFmt) + " ${d.year}"

/** Your usual work hours, the days that could have been from home, and the ones you've counted. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeWorkScreen(vm: MainViewModel, onBack: () -> Unit) {
    val usual by vm.workHours.collectAsState()
    val ask by vm.askHomeWork.collectAsState()
    val said by vm.homeWork.collectAsState()
    val days by vm.days.collectAsState()
    val counted by vm.counted.collectAsState()
    val today = LocalDate.now(vm.zone)
    var editing by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf<HomeWorkDay?>(null) }
    var ticked by rememberSaveable { mutableStateOf(listOf<Long>()) }
    var shownDays by rememberSaveable { mutableIntStateOf(10) }
    var shownCounted by rememberSaveable { mutableIntStateOf(10) }

    // The visit you're in grows every minute, which changes nothing about the days before.
    val entries by vm.repo.timeEntries.collectAsState(initial = emptyList())
    val asleep by vm.asleep.collectAsState()
    val tree by vm.tree.collectAsState()
    val open by produceState<List<HomeWork.Suggestion>?>(null, entries, asleep, usual, said, today, days, tree) {
        value = withContext(Dispatchers.Default) { HomeWork.unanswered(entries, asleep, usual, said.map { it.date }.toSet(), today, days, tree) }
    }
    val marked = remember(said) { said.filter { it.worked }.map { it.toCore() }.sortedByDescending { it.date } }
    val ms = remember(counted) { HomeWork.byDay(counted.entries, counted.rollups.days).mapValues { (_, v) -> v.sumOf { it.ms } } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
        ScreenTitle("Work from home")
        Text("Hours you work from home count as Work instead of Home. Only the time you were at home and awake counts, and time at the office counts as it always has.", color = Quiet, fontSize = 13.sp)

        SectionLabel("Your usual work hours")
        Card {
            Row(Modifier.fillMaxWidth().clickable { editing = true }.heightIn(min = 52.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(hours(usual.startMin, usual.endMin), Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text("Change", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            FlowRow(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DayOfWeek.entries.forEach { d ->
                    FilterChip(d in usual.days, { vm.setWorkHours(usual.copy(days = if (d in usual.days) usual.days - d else usual.days + d), past = false) }, { Text(d.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)) })
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Ask me on days I’m at home", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text("A notification in the morning, and another if you come home from work with an hour or more to go", color = Quiet, fontSize = 12.5.sp)
                }
                Switch(ask, { vm.setAskHomeWork(it) })
            }
        }

        val list = open
        SectionLabel("Which of these did you work from home?")
        Card {
            if (list == null) Text("Working it out…", Modifier.padding(14.dp), color = Quiet, fontSize = 14.sp)
            else if (list.isEmpty()) Text("No days left to go through. Days you were at home for an hour or more of your work hours are listed here.", Modifier.padding(14.dp), color = Quiet, fontSize = 14.sp)
            else {
                val showing = list.take(shownDays)
                Row(Modifier.padding(horizontal = 6.dp)) {
                    TextButton(onClick = { ticked = (ticked + showing.map { it.day.date.toEpochDay() }).distinct() }) { Text("Tick all shown") }
                    TextButton(onClick = { ticked = emptyList() }, enabled = ticked.isNotEmpty()) { Text("Clear") }
                }
                showing.forEach { s ->
                    val key = s.day.date.toEpochDay(); val on = key in ticked
                    HorizontalDivider(color = Line)
                    Row(Modifier.fillMaxWidth().clickable { ticked = if (on) ticked - key else ticked + key }.heightIn(min = 56.dp).padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, { ticked = if (on) ticked - key else ticked + key })
                        Column(Modifier.weight(1f)) {
                            Text(nameOf(s.day.date, today), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text("${hours(s.day.startMin, s.day.endMin)}, ${Fmt.duration(s.homeMs)} at home" + if (s.workMs >= 60_000) ", ${Fmt.duration(s.workMs)} at work" else "", color = Quiet, fontSize = 12.5.sp)
                        }
                    }
                }
                if (list.size > shownDays) TextButton(onClick = { shownDays += 20 }, modifier = Modifier.padding(horizontal = 6.dp)) { Text("Show earlier days (${list.size - shownDays})") }
            }
        }
        val chosen = list.orEmpty().filter { it.day.date.toEpochDay() in ticked }.map { it.day }
        if (chosen.isNotEmpty()) Button(onClick = { vm.workedFromHome(chosen); ticked = emptyList() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text(if (chosen.size == 1) "Count this day as worked from home" else "Count these ${chosen.size} days as worked from home")
        }
        if (!list.isNullOrEmpty()) Text("You can change the hours of any day once it’s counted, and undo it all under Recently changed.", Modifier.padding(top = 6.dp), color = Quiet, fontSize = 12.sp)

        if (marked.isNotEmpty()) {
            SectionLabel("Days you’ve counted")
            Card {
                marked.take(shownCounted).forEachIndexed { i, d ->
                    if (i > 0) HorizontalDivider(color = Line)
                    Row(Modifier.fillMaxWidth().clickable { changing = d }.heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(nameOf(d.date, today), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(hours(d.startMin, d.endMin), color = Quiet, fontSize = 12.5.sp)
                        }
                        Text(Fmt.duration(ms[d.date] ?: 0), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (marked.size > shownCounted) TextButton(onClick = { shownCounted += 20 }, modifier = Modifier.padding(horizontal = 6.dp)) { Text("Show earlier days (${marked.size - shownCounted})") }
            }
        }
        Spacer(Modifier.height(28.dp))
    }

    if (editing) {
        val same = marked.count { it.startMin == usual.startMin && it.endMin == usual.endMin }
        var past by remember { mutableStateOf(false) }
        HoursDialog("Your usual work hours", usual.startMin, usual.endMin, onSave = { s, e -> vm.setWorkHours(usual.copy(startMin = s, endMin = e), past && same > 0) }, onDismiss = { editing = false }) {
            if (same > 0) Row(Modifier.fillMaxWidth().clickable { past = !past }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(past, { past = it })
                Text(if (same == 1) "Also change the day already counted with these hours" else "Also change the $same days already counted with these hours", fontSize = 13.sp)
            }
        }
    }
    changing?.let { d -> DayHoursDialog(vm, d, usual) { changing = null } }
}

/** On Today: what's counted as worked from home that day, or the question if it could have been. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeWorkCard(vm: MainViewModel, day: LocalDate) {
    val said by vm.homeWork.collectAsState()
    val usual by vm.workHours.collectAsState()
    val entries by vm.entries.collectAsState()
    val asleep by vm.asleep.collectAsState()
    val days by vm.days.collectAsState()
    val tree by vm.tree.collectAsState()
    val today = LocalDate.now(vm.zone)
    if (day > today) return
    val row = said.lastOrNull { it.date == day }
    var changing by remember(day) { mutableStateOf<HomeWorkDay?>(null) }
    val now = System.currentTimeMillis()
    // Today it's asked as soon as the notification would be; another day needs an hour at home to have been one.
    val asked = remember(entries, asleep, usual, row, day, days, tree) {
        if (row?.worked == true) null
        else (if (day == today) HomeWork.question(entries, usual, row?.let { HomeWork.Said(it.worked, it.atMs) }, now, days, tree)?.day else null)
            ?: HomeWork.suggest(entries, asleep, usual, day, days, tree)?.day?.takeIf { day.dayOfWeek in usual.days && row == null }
    }
    val wasHome = remember(entries, day, days, tree) {
        val from = days.startOf(day); val to = days.startOf(day.plusDays(1))
        entries.any { it.placeId != null && it.endMs > from && it.startMs < to && tree.isWithin(it.categoryId, app.lifedata.core.CategoryTree.HOME_ID) }
    }
    if (row?.worked == true) Card(Modifier.padding(top = 12.dp)) {
        Row(Modifier.fillMaxWidth().clickable { changing = row.toCore() }.heightIn(min = 52.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (day == today) "Working from home" else "Worked from home", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(hours(row.startMin, row.endMin), color = Quiet, fontSize = 12.5.sp)
            }
            Text("Change", color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    } else if (asked != null) Card(Modifier.padding(top = 12.dp)) {
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp)) {
            Text(if (day == today) "Working from home today?" else "Did you work from home?", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text("Yes counts ${hours(asked.startMin, asked.endMin)} as Work, for the time you were at home.", color = Quiet, fontSize = 12.5.sp)
        }
        FlowRow(Modifier.padding(horizontal = 6.dp)) {
            TextButton(onClick = { vm.workedFromHome(listOf(asked)) }) { Text("Yes") }
            TextButton(onClick = { changing = asked }) { Text("Yes, other hours") }
            TextButton(onClick = { vm.notFromHome(day) }) { Text("No") }
        }
    } else if (wasHome) TextButton(onClick = { changing = HomeWorkDay(day, usual.startMin, usual.endMin) }) {
        Text(if (day == today) "I’m working from home" else "I worked from home")
    }
    changing?.let { d -> DayHoursDialog(vm, d, usual) { changing = null } }
}

@Composable
private fun DayHoursDialog(vm: MainViewModel, d: HomeWorkDay, usual: WorkHours, onClose: () -> Unit) {
    val said by vm.homeWork.collectAsState()
    val on = said.any { it.worked && it.date == d.date }
    HoursDialog(d.date.format(DateTimeFormatter.ofPattern("EEEE d MMMM")), d.startMin, d.endMin,
        onSave = { s, e -> vm.workedFromHome(listOf(d.copy(startMin = s, endMin = e))) }, onDismiss = onClose) {
        Text("Your usual hours are ${hours(usual.startMin, usual.endMin)}. Only the time you’re at home in these hours counts.", Modifier.padding(top = 6.dp), color = Quiet, fontSize = 12.5.sp)
        if (on) TextButton(onClick = { vm.notFromHome(d.date); onClose() }) { Text("I wasn’t working from home", color = Danger) }
    }
}

/** Pick when work starts and ends, on the same day. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HoursDialog(title: String, startMin: Int, endMin: Int, onSave: (Int, Int) -> Unit, onDismiss: () -> Unit, more: @Composable () -> Unit = {}) {
    val start = rememberTimePickerState(startMin / 60 % 24, startMin % 60, is24Hour = false)
    val end = rememberTimePickerState(endMin / 60 % 24, endMin % 60, is24Hour = false)
    var tab by remember { mutableIntStateOf(0) }
    val from = start.hour * 60 + start.minute
    // Midnight as an end is the one at the end of the day.
    val to = (end.hour * 60 + end.minute).let { if (it == 0) 24 * 60 else it }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TabRow(selectedTabIndex = tab) {
                    Tab(tab == 0, onClick = { tab = 0 }, text = { Text("Start") })
                    Tab(tab == 1, onClick = { tab = 1 }, text = { Text("End") })
                }
                Spacer(Modifier.height(12.dp))
                if (tab == 0) TimeInput(start) else TimeInput(end)
                if (to > from) Text("${hours(from, to)}, ${Fmt.duration((to - from) * 60_000L)}", color = Quiet, fontSize = 13.sp)
                else Text("The end has to be after the start.", color = Danger, fontSize = 13.sp)
                more()
            }
        },
        confirmButton = { TextButton(enabled = to > from, onClick = { onSave(from, to); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
