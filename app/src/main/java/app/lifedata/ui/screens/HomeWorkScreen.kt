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
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.Early
import app.lifedata.core.HomeWork
import app.lifedata.core.HomeWorkDay
import app.lifedata.core.LocalDays
import app.lifedata.core.Span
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
    val worked by vm.worked.collectAsState()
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
    val open by produceState<List<HomeWork.Suggestion>?>(null, entries, asleep, usual, worked, today, days, tree) {
        value = withContext(Dispatchers.Default) { HomeWork.unanswered(entries, asleep, usual, worked.known(days), today, days, tree) }
    }
    val marked = remember(said) { said.filter { it.worked }.map { it.toCore() }.sortedByDescending { it.date } }
    val home = remember(counted) { HomeWork.byDay(counted.entries, counted.rollups.days) }
    // Days from EARLY show when you started and finished at home.
    val listed = remember(marked, home, worked) {
        (marked.map { it to false } + home.filterKeys { it !in worked.answered }.map { (d, v) -> dayOf(d, v, days) to true }).sortedByDescending { it.first.date }
    }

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
                    Text(if (vm.early.collectAsState().value.connected) "Not needed while your hours come from EARLY" else "A notification in the morning, and another if you come home from work with an hour or more to go", color = Quiet, fontSize = 12.5.sp)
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

        EarlyCard(vm) { changing = it }

        if (listed.isNotEmpty()) {
            SectionLabel("Days you’ve counted")
            Card {
                listed.take(shownCounted).forEachIndexed { i, (d, early) ->
                    if (i > 0) HorizontalDivider(color = Line)
                    Row(Modifier.fillMaxWidth().clickable { changing = d }.heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(nameOf(d.date, today), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(hours(d.startMin, d.endMin) + if (early) ", from EARLY" else "", color = Quiet, fontSize = 12.5.sp)
                        }
                        Text(Fmt.duration(home[d.date].orEmpty().sumOf { it.ms }), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (listed.size > shownCounted) TextButton(onClick = { shownCounted += 20 }, modifier = Modifier.padding(horizontal = 6.dp)) { Text("Show earlier days (${listed.size - shownCounted})") }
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

/** From when you first worked at home that day to when you last did. */
private fun dayOf(d: LocalDate, spans: List<Span>, days: LocalDays): HomeWorkDay {
    fun min(ms: Long) = days.at(ms).toLocalTime().let { it.hour * 60 + it.minute }
    return HomeWorkDay(d, min(spans.first().startMs), if (spans.last().endMs >= days.startOf(d.plusDays(1))) 24 * 60 else min(spans.last().endMs))
}

/** Connecting EARLY, what counts as work there, and entries that look like they were left running. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EarlyCard(vm: MainViewModel, onChange: (HomeWorkDay) -> Unit) {
    val state by vm.early.collectAsState()
    val tracked by vm.tracked.collectAsState()
    val worked by vm.worked.collectAsState()
    val days by vm.days.collectAsState()
    val today = LocalDate.now(vm.zone)
    var connecting by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val activities = remember(tracked) { tracked.groupBy { it.activity }.map { (name, l) -> Triple(name, l.last().work, l.sumOf { it.endMs - it.startMs }) }.sortedByDescending { it.third } }
    val long = remember(tracked, worked, state, days) {
        tracked.filter { it.work && it.endMs - it.startMs >= Early.LONG_MS && it.externalId !in state.fine && days.date(it.startMs) !in worked.answered && days.date(it.startMs) >= today.minusDays(60) }.sortedByDescending { it.startMs }.take(5)
    }
    SectionLabel("Hours from EARLY")
    Card {
        if (!state.connected) {
            Text("If you track your work in EARLY, LifeData can read your hours from there. What you tracked while you were at home counts as Work, so there’s nothing to tick off.", Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp), color = Quiet, fontSize = 13.sp)
            TextButton(onClick = { connecting = true }, modifier = Modifier.padding(horizontal = 6.dp)) { Text("Connect EARLY") }
            return@Card
        }
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text("Connected", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            val problem = state.problem
            if (state.busy) Text("Reading your hours…", color = Quiet, fontSize = 12.5.sp)
            else if (problem != null) Text(problem, color = Danger, fontSize = 12.5.sp)
            else Text(if (state.lastMs == 0L) "Your hours haven’t been read yet. LifeData tries again when you open it." else "${tracked.size} entries, read ${days.at(state.lastMs).format(DateTimeFormatter.ofPattern("EEE d MMM, h:mm a"))}", color = Quiet, fontSize = 12.5.sp)
        }
        if (activities.isNotEmpty()) {
            Text("What counts as work", Modifier.padding(horizontal = 14.dp), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            FlowRow(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                activities.forEach { (name, work, _) -> FilterChip(work, { vm.setEarlyWork(name, !work) }, { Text(name) }) }
            }
        }
        Row(Modifier.padding(horizontal = 6.dp)) {
            TextButton(enabled = !state.busy, onClick = { vm.syncEarly(everything = true) }) { Text("Read again") }
            if (state.problem != null) TextButton(onClick = { connecting = true }) { Text("New key") }
            TextButton(onClick = { leaving = true }) { Text("Disconnect", color = Danger) }
        }
    }
    if (long.isNotEmpty()) {
        SectionLabel("Left running?")
        Card {
            long.forEachIndexed { i, t ->
                if (i > 0) HorizontalDivider(color = Line)
                Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp)) {
                    Text("${t.activity}, ${Fmt.duration(t.endMs - t.startMs)}", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text("${nameOf(days.date(t.startMs), today)}, ${Fmt.clocks(t.startMs, t.endMs, null, vm.zone)}", color = Quiet, fontSize = 12.5.sp)
                }
                Row(Modifier.padding(horizontal = 6.dp)) {
                    TextButton(onClick = { vm.earlyFine(t.externalId) }) { Text("It’s right") }
                    TextButton(onClick = {
                        val d = days.date(t.startMs)
                        val that = tracked.filter { it.work && days.date(it.startMs) == d }
                        onChange(dayOf(d, listOf(Span(that.first().startMs, minOf(that.maxOf { it.endMs }, days.startOf(d.plusDays(1))))), days))
                    }) { Text("Change that day here") }
                }
            }
        }
        Text("You can fix an entry in EARLY instead, and LifeData picks it up the next time it reads your hours.", Modifier.padding(top = 6.dp), color = Quiet, fontSize = 12.sp)
    }
    if (connecting) ConnectDialog(vm) { connecting = false }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false }, title = { Text("Disconnect EARLY?") },
        text = { Text("The key and the hours read from EARLY are removed from LifeData, so those days count as Home again unless you’ve given them hours here. Nothing changes in EARLY.") },
        confirmButton = { TextButton(onClick = { vm.disconnectEarly(); leaving = false }) { Text("Disconnect", color = Danger) } },
        dismissButton = { TextButton(onClick = { leaving = false }) { Text("Cancel") } },
    )
}

@Composable
private fun ConnectDialog(vm: MainViewModel, onClose: () -> Unit) {
    var key by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("Connect EARLY") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("In EARLY, open My account and choose Generate API key. Paste both parts here. The secret is only shown once, and a new key stops the one before from working.", fontSize = 13.sp)
                OutlinedTextField(key, { key = it }, singleLine = true, label = { Text("API key") }, modifier = Modifier.padding(top = 8.dp))
                OutlinedTextField(secret, { secret = it }, singleLine = true, label = { Text("API secret") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.padding(top = 8.dp))
                Text("They’re kept only in LifeData on this phone, and aren’t in your backup.", Modifier.padding(top = 6.dp), color = Quiet, fontSize = 12.sp)
                problem?.let { Text(it, Modifier.padding(top = 6.dp), color = Danger, fontSize = 13.sp) }
            }
        },
        confirmButton = { TextButton(enabled = !busy && key.isNotBlank() && secret.isNotBlank(), onClick = {
            busy = true; problem = null
            vm.connectEarly(key.trim(), secret.trim()) { busy = false; problem = it; if (it == null) onClose() }
        }) { Text(if (busy) "Checking…" else "Connect") } },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("Cancel") } },
    )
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
    val worked by vm.worked.collectAsState()
    val counted by vm.counted.collectAsState()
    val row = said.lastOrNull { it.date == day }
    var changing by remember(day) { mutableStateOf<HomeWorkDay?>(null) }
    val now = System.currentTimeMillis()
    val early by vm.early.collectAsState()
    // With EARLY, today's hours come in once you've tracked them. Otherwise it's asked as soon as the notification would be; another day needs an hour at home to have been one.
    val asked = remember(entries, asleep, usual, row, worked, early.connected, day, days, tree) {
        if (row?.worked == true || (row == null && day in worked.known(days)) || (day == today && early.connected)) null
        else (if (day == today) HomeWork.question(entries, usual, row?.let { HomeWork.Said(it.worked, it.atMs) }, now, days, tree)?.day else null)
            ?: HomeWork.suggest(entries, asleep, usual, day, days, tree)?.day?.takeIf { day.dayOfWeek in usual.days && row == null }
    }
    val wasHome = remember(entries, day, days, tree) {
        val from = days.startOf(day); val to = days.startOf(day.plusDays(1))
        entries.any { it.placeId != null && it.endMs > from && it.startMs < to && tree.isWithin(it.categoryId, app.lifedata.core.CategoryTree.HOME_ID) }
    }
    val tracked = if (row != null) null else remember(counted, day) { HomeWork.byDay(counted.entries, counted.rollups.days)[day] }
    val shown = row?.takeIf { it.worked }?.toCore() ?: tracked?.let { dayOf(day, it, days) }
    if (shown != null) Card(Modifier.padding(top = 12.dp)) {
        Row(Modifier.fillMaxWidth().clickable { changing = shown }.heightIn(min = 52.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (day == today) "Working from home" else "Worked from home", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(hours(shown.startMin, shown.endMin) + if (tracked != null) ", ${Fmt.duration(tracked.sumOf { it.ms })} from EARLY" else "", color = Quiet, fontSize = 12.5.sp)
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
    val worked by vm.worked.collectAsState()
    val days by vm.days.collectAsState()
    val row = said.lastOrNull { it.date == d.date }
    val tracked = worked.tracked.any { it.work && days.date(it.startMs) == d.date }
    val on = row?.worked == true || (row == null && tracked)
    HoursDialog(d.date.format(DateTimeFormatter.ofPattern("EEEE d MMMM")), d.startMin, d.endMin,
        onSave = { s, e -> vm.workedFromHome(listOf(d.copy(startMin = s, endMin = e))) }, onDismiss = onClose) {
        Text("Your usual hours are ${hours(usual.startMin, usual.endMin)}. Only the time you’re at home in these hours counts.", Modifier.padding(top = 6.dp), color = Quiet, fontSize = 12.5.sp)
        if (tracked && row != null) TextButton(onClick = { vm.useEarly(d.date); onClose() }) { Text("Use the hours from EARLY") }
        if (tracked && row == null) Text("Saving puts these in place of what EARLY has for this day.", color = Quiet, fontSize = 12.5.sp)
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
