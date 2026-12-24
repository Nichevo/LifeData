package app.lifedata.ui.screens

import android.os.Process
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.biometric.BiometricManager
import app.lifedata.sync.DropboxSync
import app.lifedata.sync.SyncPrefs
import app.lifedata.sync.SyncWorker
import app.lifedata.ui.Card
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import app.lifedata.ui.SectionLabel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Dropbox, encrypted backup and app lock settings. [refreshKey] changes when the screen resumes. */
@Composable
fun SyncSection(vm: MainViewModel, refreshKey: Int) {
    val context = LocalContext.current
    val dropbox = remember { DropboxSync(context) }
    val prefs = remember { SyncPrefs(context) }
    var connected by remember(refreshKey) { mutableStateOf(dropbox.isConnected) }
    var status by remember(refreshKey) { mutableStateOf(prefs.lastSyncResult) }
    var hasPass by remember(refreshKey) { mutableStateOf(prefs.backupPassphrase != null) }
    var lock by remember { mutableStateOf(prefs.appLock) }
    var askPass by remember { mutableStateOf(false) }
    var backups by remember { mutableStateOf<List<DropboxSync.Backup>?>(null) }
    var restoreStatus by remember { mutableStateOf<String?>(null) }
    var canUndo by remember(refreshKey) { mutableStateOf(dropbox.canUndoRestore()) }
    var askUndo by remember { mutableStateOf(false) }

    /** Runs a restore step, then closes the app so the swap happens on a clean start. */
    fun restoring(step: suspend () -> String) = vm.io {
        restoreStatus = "Restoring…"
        val r = runCatching { step() }
        restoreStatus = r.getOrElse { "Nothing was restored: ${it.message}" }
        if (r.isSuccess) {
            kotlinx.coroutines.delay(2_500)
            Process.killProcess(Process.myPid())
        }
    }

    SectionLabel("Dropbox")
    Card {
        if (!dropbox.isConfigured) {
            Text("Dropbox isn't set up in this build yet (the app key is missing).", Modifier.padding(14.dp), color = Quiet, fontSize = 13.sp)
        } else if (!connected) {
            Text("Copies your data to a LifeData folder in your Dropbox every night, on Wi-Fi while charging.",
                Modifier.padding(14.dp), color = Ink, fontSize = 14.sp)
            OutlinedButton(onClick = { dropbox.startSignIn() }, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp)) { Text("Connect Dropbox") }
        } else {
            Text("Connected. Syncs nightly on Wi-Fi while charging: CSV, GeoJSON, daily GPX" + if (hasPass) ", and an encrypted backup." else ".",
                Modifier.padding(14.dp), color = Ink, fontSize = 14.sp)
            status?.let { Text(it + (prefs.lastSyncMs.takeIf { t -> t > 0 }?.let { t -> " (" + Fmt.dayAndClock(t, vm.zone) + ")" } ?: ""),
                Modifier.padding(horizontal = 14.dp), color = Quiet, fontSize = 12.5.sp) }
            Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    vm.io {
                        status = "Syncing…"
                        status = runCatching { dropbox.syncNow() }.getOrElse { prefs.syncProblem = it.message ?: it.javaClass.simpleName; "Sync failed: ${it.message}" }
                    }
                }, modifier = Modifier.weight(1f)) { Text("Sync now") }
                OutlinedButton(onClick = { dropbox.disconnect(); connected = false }, modifier = Modifier.weight(1f)) { Text("Disconnect") }
            }
        }
    }

    if (connected) {
        var carStatus by remember(refreshKey) { mutableStateOf(prefs.mileageResult) }
        var folder by remember { mutableStateOf(prefs.mileageFolder.orEmpty()) }
        SectionLabel("Car trips from your mileage app")
        Card {
            Text("Checked automatically when you open LifeData and about every hour. LifeData only reads that folder, never changes it.",
                Modifier.padding(14.dp), color = Ink, fontSize = 14.sp)
            carStatus?.let { Text(it + (prefs.mileageLastMs.takeIf { t -> t > 0 }?.let { t -> " (" + Fmt.dayAndClock(t, vm.zone) + ")" } ?: ""),
                Modifier.padding(horizontal = 14.dp), color = Quiet, fontSize = 12.5.sp) }
            androidx.compose.material3.OutlinedTextField(
                folder, { folder = it }, singleLine = true,
                label = { Text("Folder (blank = /mileage, /MileageLog or /LifeData/MileageLog)") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            )
            OutlinedButton(onClick = {
                prefs.mileageFolder = folder.trim().ifBlank { null }
                vm.io {
                    carStatus = "Checking…"
                    carStatus = runCatching { app.lifedata.sync.MileageLogImport(context).run() }.getOrElse { "Couldn't check: ${it.message}" }
                }
            }, modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) { Text("Check now") }
        }
    }

    SectionLabel("Backup")
    Card {
        Text(
            if (hasPass) "Encrypted backups are on, with a copy kept from each of the last 7 days and 6 months. You'll need your passphrase to restore on a new phone."
            else "Set a passphrase to include an encrypted copy of everything in each Dropbox sync. A copy from each of the last 7 days and 6 months is kept too. Without the passphrase, no one can read the backup, including Dropbox.",
            Modifier.padding(14.dp), color = Ink, fontSize = 14.sp,
        )
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { askPass = true }, modifier = Modifier.weight(1f)) { Text(if (hasPass) "Change passphrase" else "Set passphrase") }
            OutlinedButton(onClick = {
                restoreStatus = "Looking for backups…"
                vm.io {
                    runCatching { dropbox.backups() }
                        .onSuccess { found -> restoreStatus = if (found.isEmpty()) "No backups in Dropbox yet." else null; backups = found.ifEmpty { null } }
                        .onFailure { restoreStatus = "Couldn't look for backups: ${it.message}" }
                }
            }, enabled = connected, modifier = Modifier.weight(1f)) { Text("Restore") }
        }
        restoreStatus?.let { Text(it, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp), color = Ink, fontSize = 13.sp) }
        if (canUndo) TextButton(onClick = { askUndo = true }, modifier = Modifier.padding(horizontal = 6.dp)) { Text("Undo the last restore") }
    }

    SectionLabel("Privacy")
    Card {
        val canLock = BiometricManager.from(context).canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL,
        ) == BiometricManager.BIOMETRIC_SUCCESS
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("App lock", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(if (canLock) "Fingerprint, face or screen lock to open LifeData. Also hides it in the recent apps view" else "Set up a screen lock on your phone first", color = Quiet, fontSize = 12.5.sp)
            }
            Switch(lock, { lock = it; prefs.appLock = it; (context as? app.lifedata.ui.MainActivity)?.hidePreview() }, enabled = canLock)
        }
    }

    if (askPass) PassDialog("Backup passphrase", "At least 8 characters. Write it down: it can't be recovered.", setting = true, onDismiss = { askPass = false }) { p ->
        prefs.backupPassphrase = p; hasPass = true; askPass = false
        if (connected) SyncWorker.runNow(context)
    }
    backups?.let { found ->
        var picked by remember(found) { mutableStateOf(found.first()) }
        PassDialog("Restore from Dropbox", "This replaces everything on this phone with the backup. Enter the passphrase it was made with.",
            onDismiss = { backups = null },
            extra = {
                if (found.size > 1) Column(Modifier.padding(top = 8.dp).heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                    found.forEach { b ->
                        Row(Modifier.fillMaxWidth().clickable { picked = b }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = b == picked, onClick = { picked = b })
                            Text(describe(b, vm.zone), fontSize = 14.sp)
                        }
                    }
                } else Text(describe(picked, vm.zone), Modifier.padding(top = 8.dp), fontSize = 14.sp)
            },
        ) { p ->
            val b = picked
            backups = null
            restoring { dropbox.restore(b, p) }
        }
    }
    if (askUndo) AlertDialog(
        onDismissRequest = { askUndo = false },
        title = { Text("Undo the last restore?") },
        text = { Text("Puts back what was on this phone before the restore. Anything recorded since then goes, but you can come back to it the same way.") },
        confirmButton = { TextButton(onClick = { askUndo = false; restoring { dropbox.undoRestore() } }) { Text("Undo restore") } },
        dismissButton = { TextButton(onClick = { askUndo = false }) { Text("Cancel") } },
    )
}

private fun describe(b: DropboxSync.Backup, zone: ZoneId): String {
    val day = DateTimeFormatter.ofPattern("d MMM yyyy").format(Instant.ofEpochMilli(b.savedMs).atZone(zone))
    return "$day, ${Fmt.clock(b.savedMs, zone)} (${"%.1f".format(b.sizeBytes / 1_048_576.0)} MB)" + when { b.current -> ", latest"; b.setAside -> ", from another phone or install"; else -> "" }
}

@Composable
internal fun PassDialog(
    title: String, body: String, onDismiss: () -> Unit, extra: @Composable () -> Unit = {},
    /** Choosing a new one: typed twice, because a slip would lock you out of every backup made with it. */
    setting: Boolean = false, onOk: (String) -> Unit,
) {
    var p by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    val hidden = if (show) VisualTransformation.None else PasswordVisualTransformation()
    // Keeps the keyboard from learning it, and from changing what you typed.
    val keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(body, fontSize = 13.sp)
                extra()
                OutlinedTextField(p, { p = it }, singleLine = true, visualTransformation = hidden, keyboardOptions = keyboard,
                    label = { Text("Passphrase") }, modifier = Modifier.padding(top = 8.dp))
                if (setting) OutlinedTextField(again, { again = it }, singleLine = true, visualTransformation = hidden, keyboardOptions = keyboard,
                    label = { Text("The same again") }, isError = again.isNotEmpty() && !p.startsWith(again),
                    supportingText = { if (again.isNotEmpty() && !p.startsWith(again)) Text("These don't match") }, modifier = Modifier.padding(top = 8.dp))
                Row(Modifier.clickable { show = !show }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(show, { show = it })
                    Text("Show it", fontSize = 14.sp)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onOk(p) }, enabled = p.length >= 8 && (!setting || p == again)) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
