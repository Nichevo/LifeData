package app.lifedata.ui.screens

import app.lifedata.ui.tone
import app.lifedata.ui.Paper
import app.lifedata.ui.Good
import app.lifedata.ui.Less
import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.data.Repository
import app.lifedata.sync.BackupContents
import app.lifedata.sync.DropboxSync
import app.lifedata.sync.SyncPrefs
import app.lifedata.tracking.TrackingPrefs
import app.lifedata.tracking.TrackingService
import app.lifedata.ui.Accent
import app.lifedata.ui.Allowed
import app.lifedata.ui.Card
import app.lifedata.ui.Dot
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.Line
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import app.lifedata.ui.SectionLabel
import app.lifedata.ui.appSettings
import app.lifedata.ui.batteryIntent
import app.lifedata.ui.rememberAsk
import app.lifedata.ui.rememberReturns
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val Bad: Color get() = Less
private val Missed: Color get() = tone(0xFFE9C6BE, 0xFF7A463B)
private val Recorded: Color get() = Fmt.color(0xFF1F9A8A)
private val Gps: Color get() = tone(0xFF9DB7EC, 0xFF5B7DBF)

/** One thing recording or your copies depend on. [ok] is null for something you simply haven't set up. */
private class Check(val title: String, val detail: String, val ok: Boolean?, val action: String = "Fix", val fix: (() -> Unit)? = null)

/** Whether LifeData is recording, what it missed, what Android allows, and whether your backup really opens. */
@Composable
fun HealthScreen(vm: MainViewModel, onDay: (LocalDate) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var changes by remember { mutableIntStateOf(0) }
    val ask = rememberAsk { changes++ }
    val returns = rememberReturns()
    val latest by vm.latestPoint.collectAsState()
    val health by produceState<Repository.Health?>(null, changes, returns, latest?.timeMs) { value = vm.health() }

    val recorder = remember(changes, returns, latest?.timeMs) { recorderChecks(context, ask) { changes++ } }
    val copies = remember(changes, returns) { copyChecks(context, vm, onBack) }
    val toFix = (recorder + copies).count { it.ok == false }
    val paused by app.lifedata.tracking.Pausing.untilMs.collectAsState()
    val on = remember(changes, returns) { TrackingPrefs(context).enabled }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Back") }
        Text("Recording health", Modifier.padding(bottom = 12.dp), color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Card {
            CheckRow(Check(
                (if (!on) "Recording is off" else if (paused > 0) "Paused until " + Fmt.until(paused, vm.zone) else if (!TrackingService.running) "Recording has stopped" else "Recording") + when (toFix) {
                    0 -> if (on && paused == 0L) ", all good" else ""
                    1 -> ", one thing to fix"
                    else -> ", $toFix things to fix"
                },
                latest?.let { "Last fix " + Fmt.ago(it.timeMs, vm.zone) } ?: "No location yet", if (paused > 0 && toFix == 0) null else on && toFix == 0,
            ), big = true)
        }
        health?.let { MissedCard(it, onDay) }
        SectionLabel("What Android allows")
        Card { recorder.forEachIndexed { i, c -> if (i > 0) Divider(); CheckRow(c) } }
        SectionLabel("Copies")
        Card {
            copies.forEachIndexed { i, c -> if (i > 0) Divider(); CheckRow(c) }
            if (DropboxSync(context).isConnected) { Divider(); BackupTest(vm) }
        }
        Spacer(Modifier.height(24.dp))
    }
}

private fun recorderChecks(context: Context, ask: (String) -> Unit, refresh: () -> Unit): List<Check> = buildList {
    val may = Allowed(context)
    fun open(i: Intent) = context.startActivity(i)
    if (TrackingPrefs(context).enabled && !TrackingService.running) add(Check("Recorder", "Stopped by Android", false, "Start") { TrackingService.start(context); refresh() })
    if (!TrackingService.locationOn(context)) add(Check("Location on this phone", "Switched off, so nothing can be recorded", false, "Turn on") { open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) })
    add(Check("Location, all the time",
        if (may.background) "Allowed" else if (may.location) "Only while LifeData is open: it stops when you close it" else "Not allowed",
        may.background) { ask(if (may.location) Manifest.permission.ACCESS_BACKGROUND_LOCATION else Manifest.permission.ACCESS_FINE_LOCATION) })
    add(Check("Physical activity", if (may.activity) "Allowed" else "Not allowed: GPS stays on longer, and walks and drives aren't told apart", may.activity) { ask(Manifest.permission.ACTIVITY_RECOGNITION) })
    if (Build.VERSION.SDK_INT >= 33) add(Check("Notifications", if (may.notifications) "Allowed" else "Off: you won't hear if recording stops", may.notifications) { ask(Manifest.permission.POST_NOTIFICATIONS) })
    add(Check("Battery", if (may.restricted) "Restricted: Android can stop the recorder" else if (may.battery) "Unrestricted" else "Optimised: Android can pause the recorder",
        may.battery && !may.restricted) { open(if (may.restricted) appSettings(context) else batteryIntent(context)) })
}

/** Nightly syncs wait for Wi-Fi and a charger, so missing a night or two isn't a fault. */
private const val LATE_MS = 3 * 86_400_000L

private fun copyChecks(context: Context, vm: MainViewModel, onSetUp: () -> Unit): List<Check> {
    val p = SyncPrefs(context); val now = System.currentTimeMillis()
    fun at(ms: Long) = Fmt.dayAndClock(ms, vm.zone).replaceFirstChar { it.uppercase() }
    if (!DropboxSync(context).isConnected) return listOf(Check("Dropbox", "Not connected, so the only copy is on this phone", null, "Set up", onSetUp))
    val late = p.lastSyncMs > 0 && now - p.lastSyncMs > LATE_MS
    val sync = when {
        p.syncProblem != null -> Check("Dropbox sync", "The last try failed: ${p.syncProblem}" + (p.lastSyncMs.takeIf { it > 0 }?.let { ". Last worked " + Fmt.dayAndClock(it, vm.zone) } ?: ""), false, "Open", onSetUp)
        p.lastSyncMs == 0L -> Check("Dropbox sync", "Not yet. It runs at night, on Wi-Fi while charging", null)
        else -> Check("Dropbox sync", at(p.lastSyncMs) + (p.syncedInWeek(LocalDate.now(vm.zone))?.let { " · $it of the last 7 days" } ?: "") + if (late) ". It needs Wi-Fi and a charger" else "", !late)
    }
    // Builds before this one didn't note backups by themselves, but made one with every sync.
    val last = p.lastBackupMs.takeIf { it > 0 } ?: p.lastSyncMs
    val backup = when {
        p.backupPassphrase == null -> Check("Encrypted backup", "Not set up: a lost phone couldn't be restored", false, "Set up", onSetUp)
        last == 0L -> Check("Encrypted backup", "None yet", null)
        else -> Check("Encrypted backup", at(last) + (p.lastBackupBytes.takeIf { it > 0 }?.let { " · %.1f MB".format(it / 1_048_576.0) } ?: ""), now - last <= LATE_MS)
    }
    return listOf(sync, backup)
}

@Composable
private fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(Line))

@Composable
private fun CheckRow(c: Check, big: Boolean = false) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(22.dp).background(when (c.ok) { true -> Good; false -> Bad; null -> Fmt.color(0xFF9AA0A6) }, CircleShape), contentAlignment = Alignment.Center) {
            Text(when (c.ok) { true -> "✓"; false -> "!"; null -> "–" }, color = Paper, fontSize = 13.sp, fontWeight = FontWeight.Bold, lineHeight = 13.sp)
        }
        Column(Modifier.weight(1f)) {
            Text(c.title, color = Ink, fontSize = if (big) 17.sp else 15.sp, fontWeight = FontWeight.SemiBold)
            Text(c.detail, color = Quiet, fontSize = 12.5.sp)
        }
        if (c.ok != true && c.fix != null) OutlinedButton(onClick = c.fix) { Text(c.action) }
    }
}

@Composable
private fun MissedCard(h: Repository.Health, onDay: (LocalDate) -> Unit) {
    val short = DateTimeFormatter.ofPattern("d MMM")
    SectionLabel(if (h.days.size == 1) "Today" else "Last ${h.days.size} days")
    Card {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Heading(
                // Anything missed at all keeps it below 100.
                "${(h.fraction * 100).toInt()}% recorded",
                if (h.missedMs == 0L) "nothing missed" else "${Fmt.duration(h.missedMs)} missed on ${h.days.count { it.missedMs > 0 }.let { if (it == 1) "1 day" else "$it days" }}",
            )
            DayBars(h.days.size, 86) { i, height ->
                val f = h.days[i].fraction.toFloat()
                if (f < 1f) bar(Missed, 0f, height)
                bar(Recorded, height * (1 - f), height * f)
            }
            Row(Modifier.fillMaxWidth()) {
                Text(short.format(h.days.first().date), Modifier.weight(1f), color = Quiet, fontSize = 11.sp)
                if (h.days.size > 1) Text("Today", color = Quiet, fontSize = 11.sp)
            }
            h.worst?.let { w ->
                Row(Modifier.fillMaxWidth().clickable { onDay(w.date) }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Dot(Missed, 10.dp)
                    val long = if (w.fraction < 0.1) "all day" else "for " + Fmt.duration(w.missedMs)
                    Text("Worst: ${DateTimeFormatter.ofPattern("EEE d MMMM").format(w.date)}, " + if (h.worstWasOff) "recording was off $long" else "nothing was recorded $long",
                        Modifier.weight(1f).padding(horizontal = 8.dp), color = Quiet, fontSize = 12.5.sp)
                    Text("Fill it in", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            // Today isn't over, so it would pull the average down.
            val whole = h.gpsMs.dropLast(1).ifEmpty { h.gpsMs }
            Heading("GPS on ${Fmt.duration(whole.sum() / whole.size)} a day", "less saves battery", Modifier.padding(top = 10.dp))
            val most = h.gpsMs.max().coerceAtLeast(3_600_000L)
            DayBars(h.gpsMs.size, 44) { i, height -> (height * h.gpsMs[i] / most).coerceAtLeast(2f).let { bar(Gps, height - it, it) } }
            h.gpsEstimatedUntil?.let { Text("Estimated from the route points up to ${short.format(java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()))}.", Modifier.padding(top = 4.dp), color = Quiet, fontSize = 11.sp) }
        }
    }
}

@Composable
private fun Heading(left: String, right: String, modifier: Modifier = Modifier) = Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(left, Modifier.weight(1f), color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    Text(right, color = Quiet, fontSize = 12.sp)
}

private fun interface BarPen { fun bar(color: Color, top: Float, height: Float) }

/** One column per day. [draw] is given the day and the full height. */
@Composable
private fun DayBars(count: Int, heightDp: Int, draw: BarPen.(Int, Float) -> Unit) = Canvas(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 3.dp).height(heightDp.dp)) {
    val gap = 2.5.dp.toPx(); val w = (size.width - gap * (count - 1)) / count
    repeat(count) { i ->
        BarPen { c, top, h -> if (h > 0) drawRoundRect(c, Offset(i * (w + gap), top), Size(w, h), CornerRadius(2.5.dp.toPx())) }.draw(i, size.height)
    }
}

@Composable
private fun BackupTest(vm: MainViewModel) {
    val context = LocalContext.current
    var asking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Result<BackupContents>?>(null) }
    fun test(passphrase: String) {
        asking = false; busy = true; result = null
        vm.io { result = runCatching { DropboxSync(context).testBackup(passphrase) }; busy = false }
    }
    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
        OutlinedButton(onClick = { asking = true }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Testing…" else "Test my backup") }
        Text("Downloads the latest one, opens it with your passphrase and counts what's inside. Nothing on this phone changes.", Modifier.padding(top = 4.dp), color = Quiet, fontSize = 12.5.sp)
        result?.let { r ->
            val ok = r.isSuccess
            Text(
                r.fold({ "✓ Opened. %,d visits, %,d trips".format(it.visits, it.trips) + (it.lastMs?.let { ms -> ", up to " + Fmt.dayAndClock(ms, vm.zone) } ?: "") + "." }, { "It didn't open: ${it.message ?: it.javaClass.simpleName}" }),
                Modifier.fillMaxWidth().padding(top = 8.dp).background(if (ok) tone(0xFFE6F2EA, 0xFF1D3527) else tone(0xFFFAEBE3, 0xFF3D2A20), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
                color = if (ok) tone(0xFF1E5B35, 0xFFA6E0BA) else Bad, fontSize = 13.sp,
            )
        }
    }
    val saved = remember(asking) { SyncPrefs(context).backupPassphrase }
    if (asking) PassDialog("Test my backup", "Type the passphrase you wrote down, as you'd have to on a new phone.", onDismiss = { asking = false },
        extra = { if (saved != null) TextButton(onClick = { test(saved) }) { Text("Use the one saved on this phone") } }) { test(it) }
}
