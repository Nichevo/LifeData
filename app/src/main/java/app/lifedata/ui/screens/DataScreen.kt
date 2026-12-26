package app.lifedata.ui.screens

import android.content.Context
import android.net.Uri
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.ui.Looks
import app.lifedata.ui.Look
import app.lifedata.core.Exporters
import app.lifedata.tracking.Pausing
import app.lifedata.tracking.TrackingPrefs
import app.lifedata.tracking.TrackingService
import app.lifedata.ui.Card
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import app.lifedata.ui.ScreenTitle
import app.lifedata.ui.SectionLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream

@Composable
fun DataScreen(vm: MainViewModel, onSetup: () -> Unit, onHealth: () -> Unit, onGroups: () -> Unit, onFeed: () -> Unit, onChanges: () -> Unit, onHomeWork: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { TrackingPrefs(context) }
    var recording by remember { mutableStateOf(prefs.enabled) }
    val pausedUntil by Pausing.untilMs.collectAsState()
    var pausing by remember { mutableStateOf(false) }
    val latest by vm.latestPoint.collectAsState()
    val pointsToday by vm.pointsToday.collectAsState()
    val importStatus by vm.importStatus.collectAsState()
    var message by remember { mutableStateOf<String?>(null) }
    var exported by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableStateOf(0) }
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                if (app.lifedata.sync.DropboxSync(context).finishSignIn()) message = "Dropbox connected."
                recording = prefs.enabled
                refreshKey++
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    fun export(uri: Uri?, write: suspend (Appendable) -> Unit) {
        uri ?: return
        exported = "Exporting…"
        vm.io {
            exported = runCatching { context.openToWrite(uri).bufferedWriter().use { write(it) } }.fold({ "Exported." }, { "Couldn't export: ${it.message ?: "that file can't be written to"}" })
        }
    }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { u -> export(u) { it.append(Exporters.csv(vm.repo.exportRows())) } }
    val geojson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/geo+json")) { u -> export(u) { it.append(Exporters.geoJson(vm.repo.exportRows())) } }
    val gpx = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { u -> export(u) { vm.repo.exportGpx(it) } }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        vm.io { readText(context, uri)?.let { vm.importGoogle(it) } }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        ScreenTitle("Your data")
        Card {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable(onClick = onHealth).padding(vertical = 8.dp)) {
                    Text("Recording  ›", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(
                        if (recording && pausedUntil > 0) "Paused until " + Fmt.until(pausedUntil, vm.zone)
                        else if (recording) "Mode: ${prefs.mode.lowercase()}, $pointsToday points today" + (latest?.let { ", last fix " + Fmt.dayAndClock(it.timeMs, vm.zone) } ?: "")
                        else "Off", color = Quiet, fontSize = 12.5.sp,
                    )
                }
                Switch(recording, {
                    if (!it) { TrackingService.stop(context); app.lifedata.tracking.PauseTile.refresh(context); recording = false }
                    else if (TrackingService.start(context)) recording = true
                    else onSetup() // location isn't allowed yet
                })
            }
            if (recording) Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pausing = true }, modifier = Modifier.weight(1f)) { Text(if (pausedUntil > 0) "Change pause…" else "Pause…") }
                if (pausedUntil > 0) OutlinedButton(onClick = { Pausing.resume(context.applicationContext) }, modifier = Modifier.weight(1f)) { Text("Resume") }
                else if (android.os.Build.VERSION.SDK_INT >= 33) OutlinedButton(onClick = { app.lifedata.ui.addPauseTile(context) }, modifier = Modifier.weight(1f)) { Text("Add pause button") }
            }
            OutlinedButton(onClick = onSetup, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) { Text("Setup guide: permissions and battery") }
        }
        if (pausing) app.lifedata.ui.PauseDialog { pausing = false }

        SectionLabel("Make it yours")
        Card {
            LinkRow("Your groups", "Rename, recolour, add or delete them, and file places", onGroups)
            LinkRow("Work from home", "Your work hours, and which days you worked from home", onHomeWork)
            LinkRow("Feed your own apps", "A file each day, or a signal when you arrive or leave", onFeed)
            LinkRow("Recently changed", "Undo a correction, merge or deletion from the last 30 days", onChanges)
        }

        SectionLabel("Appearance")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            Look.entries.forEachIndexed { i, l ->
                SegmentedButton(Looks.choice == l, { Looks.choose(context, l); vm.io { app.lifedata.widget.WidgetUpdater.updateAll(context) } }, SegmentedButtonDefaults.itemShape(i, Look.entries.size), icon = {}) { Text(l.label, fontSize = 13.sp, maxLines = 1) }
            }
        }
        Text("Maps and widgets change too. Following your phone, that's whenever its own dark theme comes on, such as at sunset.", Modifier.padding(top = 6.dp), color = Quiet, fontSize = 12.sp)

        SectionLabel("Master copy")
        Card {
            Text("Everything is stored on this phone and works offline. Copies only go where you send them.",
                Modifier.padding(14.dp), color = Ink, fontSize = 14.sp)
        }

        SectionLabel("Export now")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { csv.launch("lifedata.csv") }, modifier = Modifier.weight(1f)) { Text("CSV") }
            OutlinedButton(onClick = { geojson.launch("lifedata.geojson") }, modifier = Modifier.weight(1f)) { Text("GeoJSON") }
            OutlinedButton(onClick = { gpx.launch("lifedata.gpx") }, modifier = Modifier.weight(1f)) { Text("GPX") }
        }
        exported?.let { Text(it, Modifier.padding(top = 6.dp), color = Ink, fontSize = 13.sp) }
        Text("Tip: you can also save straight into any folder, including Dropbox, from the file picker.",
            Modifier.padding(top = 6.dp), color = Quiet, fontSize = 12.sp)

        SectionLabel("Import")
        Card {
            Text("Google Timeline file", Modifier.padding(start = 14.dp, top = 10.dp), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text("On your phone: Settings › Location › Location services › Timeline › Export Timeline data. Old Google Takeout files work too.",
                Modifier.padding(horizontal = 14.dp, vertical = 4.dp), color = Quiet, fontSize = 12.5.sp)
            OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "*/*")) }, modifier = Modifier.fillMaxWidth().padding(14.dp)) { Text("Choose file") }
            importStatus?.let { Text(it, Modifier.padding(start = 14.dp, bottom = 10.dp), color = Ink, fontSize = 13.sp) }
        }
        message?.let { Text(it, Modifier.padding(vertical = 8.dp), color = Quiet) }
        SyncSection(vm, refreshKey)
        app.lifedata.connect.ConnectionsSection(vm)
        DataControls(vm)
        androidx.compose.foundation.layout.Spacer(Modifier.padding(bottom = 24.dp))
    }
}

@Composable
private fun LinkRow(title: String, detail: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Text(detail, color = Quiet, fontSize = 12.5.sp)
    }
    Text("›", color = Quiet, fontSize = 18.sp)
}

/** Opens a file you picked for writing, emptying it first: without that, a shorter export would leave the end of a longer one behind. */
internal fun Context.openToWrite(uri: Uri): OutputStream =
    (runCatching { contentResolver.openOutputStream(uri, "wt") }.getOrNull() ?: contentResolver.openOutputStream(uri)) ?: throw IOException("that file can't be opened")

private suspend fun readText(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
}
