package app.lifedata.ui.screens

import app.lifedata.ui.Tint
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.core.DayFeed
import app.lifedata.data.dayFeed
import app.lifedata.data.recordedDays
import app.lifedata.feed.FeedPrefs
import app.lifedata.feed.Signals
import app.lifedata.sync.DropboxSync
import app.lifedata.sync.OlderDaysWorker
import app.lifedata.ui.Card
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import app.lifedata.ui.rememberReturns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Handing your data to apps of your own: a file a day in Dropbox, and a signal on the phone when you arrive or leave. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FeedScreen(vm: MainViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { FeedPrefs(context) }
    val returns = rememberReturns()
    val places by vm.places.collectAsState()
    var daily by remember { mutableStateOf(prefs.daily) }
    var parts by remember { mutableStateOf(prefs.parts) }
    var signals by remember { mutableStateOf(prefs.signals) }
    var chosen by remember { mutableStateOf(prefs.places) }
    var apps by remember { mutableStateOf(prefs.apps) }
    var last by remember(returns) { mutableStateOf(prefs.lastSent) }
    var pickPlaces by remember { mutableStateOf(false) }
    var pickApps by remember { mutableStateOf(false) }
    val linked = remember(returns) { DropboxSync(context).isConnected }
    val yesterday = LocalDate.now(vm.zone).minusDays(1)
    val example by produceState<String?>(null, parts, daily) {
        value = if (!daily) null else withContext(Dispatchers.IO) { runCatching { vm.repo.dayFeed(yesterday, vm.days.value, parts) }.getOrNull() ?: "Nothing was recorded yesterday." }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
        Text("Feed your own apps", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("Both are off until you turn them on.", Modifier.padding(bottom = 10.dp), color = Quiet, fontSize = 13.sp)
        Card {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                SwitchRow("A small file each day", if (linked) "In LifeData's Dropbox folder, written by the nightly sync" else "Connect Dropbox on Your data first", daily, linked || daily) { daily = it; prefs.daily = it; if (!it) OlderDaysWorker.stop(context) }
                if (daily) {
                    Text("What goes in it", Modifier.padding(top = 6.dp), color = Quiet, fontSize = 12.5.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DayFeed.Part.entries.forEach { p ->
                            // Something has to go in it.
                            FilterChip(p in parts, { val next = if (p in parts) parts - p else parts + p; if (next.isNotEmpty()) { parts = next; prefs.parts = next } },
                                label = { Text(when (p) { DayFeed.Part.MINUTES -> "Time by group"; DayFeed.Part.VISITS -> "Visits"; DayFeed.Part.TRIPS -> "Trips"; DayFeed.Part.TAGS -> "Tags" }) })
                        }
                    }
                    Text("/feed/$yesterday.json", Modifier.padding(top = 4.dp), color = Quiet, fontSize = 12.5.sp)
                    SelectionContainer {
                        Text(example?.trimEnd() ?: "", maxLines = 14, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(top = 4.dp).background(Tint, RoundedCornerShape(10.dp)).padding(10.dp), color = Ink, fontSize = 11.5.sp, lineHeight = 16.sp, fontFamily = FontFamily.Monospace)
                    }
                    Text("Times are the clocks where you were. The last seven days are sent again if you correct them. Private places aren't named, and their time is counted as ${DayFeed.PRIVATE}.",
                        Modifier.padding(top = 6.dp), color = Quiet, fontSize = 12.sp)
                    OlderDays(vm, prefs, linked)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Card {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                SwitchRow("A signal when I arrive or leave", "Sent on this phone only, not over the internet", signals) {
                    signals = it; prefs.signals = it
                    if (it) vm.io { Signals.begin(context) }
                }
                if (signals) {
                    Text("For these places", Modifier.padding(top = 6.dp), color = Quiet, fontSize = 12.5.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        places.filter { it.id in chosen }.forEach { p -> FilterChip(true, { chosen = chosen - p.id; prefs.places = chosen }, label = { Text(p.name + (if (p.isPrivate) " (private, not sent)" else "") + "  ×") }) }
                        AssistChip({ pickPlaces = true }, label = { Text("+ Add") })
                    }
                    Text("Send it to", Modifier.padding(top = 4.dp), color = Quiet, fontSize = 12.5.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        apps.forEach { a -> FilterChip(true, { apps = apps - a; prefs.apps = apps }, label = { Text(appName(context, a) + "  ×") }) }
                        AssistChip({ pickApps = true }, label = { Text("+ Choose an app") })
                    }
                    Text("Only the apps you choose receive it. Expect it 2 to 5 minutes after you arrive, once LifeData is sure you've stopped, and sooner than that when you leave.", Modifier.padding(top = 4.dp), color = Quiet, fontSize = 12.sp)
                    Text("In Tasker, use the event Intent Received with the action ${Signals.ARRIVED} or ${Signals.LEFT}. The variables are %place, %group, %time and %test.", Modifier.padding(top = 4.dp), color = Quiet, fontSize = 12.sp)
                    last?.let { (what, at) -> Text("Last sent: $what, ${Fmt.dayAndClock(at, vm.zone)}", Modifier.padding(top = 6.dp), color = Ink, fontSize = 13.sp) }
                    OutlinedButton(onClick = { vm.io { Signals.test(context); last = prefs.lastSent } }, enabled = apps.isNotEmpty(), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) { Text("Send a test") }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (pickPlaces) {
        val entries by vm.entries.collectAsState()
        val time = remember(entries) { entries.filter { it.placeId != null }.groupBy { it.placeId!! }.mapValues { (_, v) -> v.sumOf { it.endMs - it.startMs } } }
        TickDialog("For which places?", places.filter { !it.isPrivate && it.id in time }.sortedByDescending { time[it.id] }.map { it.id to it.name }, chosen, { pickPlaces = false }) { chosen = it; prefs.places = it }
    }
    if (pickApps) {
        val list by produceState<List<Pair<String, String>>?>(null) { value = withContext(Dispatchers.IO) { installed(context) } }
        list?.let { TickDialog("Send it to which apps?", it, apps, { pickApps = false }) { a -> apps = a; prefs.apps = a } }
    }
}

/** Sends every finished day there is, once: the nightly sync only covers the last seven. */
@Composable
private fun OlderDays(vm: MainViewModel, prefs: FeedPrefs, linked: Boolean) {
    val context = LocalContext.current
    var older by remember { mutableStateOf(prefs.older) }
    val recorded by produceState<List<LocalDate>?>(null) { value = withContext(Dispatchers.IO) { runCatching { vm.repo.recordedDays(vm.days.value, LocalDate.now(vm.zone)) }.getOrNull() } }
    LaunchedEffect(Unit) { while (true) { older = prefs.older; delay(1_000) } }
    val sending = older.run != 0L
    Text("Older days", Modifier.padding(top = 14.dp), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    Text(
        when {
            sending && older.total == 0 -> "Getting ready to send…"
            sending -> "Sent ${"%,d".format(older.sent)} of ${count(older.total)}. It carries on if you leave LifeData, and waits if you're offline."
            older.problem != null -> "Stopped after ${count(older.sent)}: ${older.problem}"
            older.doneMs > 0 -> "All sent ${Fmt.dayAndClock(older.doneMs, vm.zone)}. Send them again if you correct older days or change what goes in."
            else -> "Sends the same file for every finished day, so your app has your history to work with." +
                (recorded?.lastOrNull()?.let { " You have ${count(recorded!!.size)}, back to ${Fmt.day(it)} ${it.year}." } ?: "")
        },
        Modifier.padding(top = 2.dp), color = Quiet, fontSize = 12.5.sp,
    )
    OutlinedButton(
        onClick = { if (sending) OlderDaysWorker.stop(context) else OlderDaysWorker.start(context); older = prefs.older },
        enabled = sending || (linked && !recorded.isNullOrEmpty()),
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
    ) { Text(if (sending) "Stop" else if (older.problem != null) "Carry on" else if (older.doneMs > 0) "Send all my older days again" else "Send all my older days") }
}

private fun count(n: Int) = if (n == 1) "1 day" else "%,d days".format(n)

@Composable
private fun SwitchRow(title: String, detail: String, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(title, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(detail, color = Quiet, fontSize = 12.5.sp)
    }
    Switch(on, onChange, enabled = enabled)
}

@Composable
private fun <T> TickDialog(title: String, choices: List<Pair<T, String>>, ticked: Set<T>, onDismiss: () -> Unit, onChange: (Set<T>) -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
        LazyColumn {
            items(choices) { (id, name) ->
                fun toggle() = onChange(if (id in ticked) ticked - id else ticked + id)
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = ::toggle), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(id in ticked, { toggle() }); Text(name, fontSize = 15.sp)
                }
            }
        }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
)

/** Apps with an icon to open, by package and name. */
private fun installed(context: Context): List<Pair<String, String>> =
    context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { it.activityInfo.packageName }.distinct().filter { it != context.packageName }.map { it to appName(context, it) }.sortedBy { it.second.lowercase() }

private fun appName(context: Context, pkg: String): String =
    runCatching { context.packageManager.getApplicationInfo(pkg, 0).loadLabel(context.packageManager).toString() }.getOrDefault(pkg)
