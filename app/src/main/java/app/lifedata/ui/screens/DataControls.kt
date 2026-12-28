package app.lifedata.ui.screens

import app.lifedata.ui.Danger
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.data.copyTo
import app.lifedata.sync.DropboxSync
import app.lifedata.ui.Card
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
import app.lifedata.ui.Quiet
import app.lifedata.ui.SectionLabel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

object DataPrefs {
    private fun p(c: Context) = c.getSharedPreferences("data", Context.MODE_PRIVATE)
    /** Days to keep raw GPS points; 0 = forever. */
    fun keepPointsDays(c: Context) = p(c).getInt("keepPointsDays", 0)
    fun setKeepPointsDays(c: Context, d: Int) = p(c).edit().putInt("keepPointsDays", d).apply()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataControls(vm: MainViewModel) {
    val context = LocalContext.current
    var keep by remember { mutableIntStateOf(DataPrefs.keepPointsDays(context)) }
    var pickingDay by remember { mutableStateOf(false) }
    var confirmDay by remember { mutableStateOf<LocalDate?>(null) }
    var wipe by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val fullCopy = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-sqlite3")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        vm.io {
            message = "Saving a full copy…"
            message = runCatching { context.openToWrite(uri).use { vm.repo.db.copyTo(context, it) } }
                .fold({ "Saved a full copy (${it / 1024} KB)." }, { "Couldn't save a copy: ${it.message ?: "that file can't be written to"}" })
        }
    }

    SectionLabel("Data controls")
    Card {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Keep raw GPS points for", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text("Visits, trips and totals are always kept. Raw points are only needed to redraw routes and re-check old days.", color = Quiet, fontSize = 12.5.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0 to "Forever", 365 to "1 year", 180 to "6 months", 30 to "30 days").forEach { (d, label) ->
                    FilterChip(selected = keep == d, onClick = {
                        keep = d; DataPrefs.setKeepPointsDays(context, d)
                        vm.io { vm.repo.trimPoints(d) }
                    }, label = { Text(label) })
                }
            }
            OutlinedButton(onClick = { fullCopy.launch("lifedata-full.db") }, modifier = Modifier.fillMaxWidth()) { Text("Export everything (full database copy)") }
            Text("Not encrypted: keep it somewhere private. The Dropbox backup is the encrypted version.", color = Quiet, fontSize = 12.sp)
            OutlinedButton(onClick = { pickingDay = true }, modifier = Modifier.fillMaxWidth()) { Text("Delete a day…") }
            TextButton(onClick = { wipe = true }, modifier = Modifier.fillMaxWidth()) { Text("Delete all my data", color = Danger) }
            message?.let { Text(it, color = Ink, fontSize = 13.sp) }
        }
    }

    if (pickingDay) {
        val todayUtc = LocalDate.now().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val state = rememberDatePickerState(initialSelectedDateMillis = todayUtc, selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= todayUtc
        })
        DatePickerDialog(
            onDismissRequest = { pickingDay = false },
            confirmButton = { TextButton(onClick = {
                state.selectedDateMillis?.let { confirmDay = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                pickingDay = false
            }) { Text("Next") } },
            dismissButton = { TextButton(onClick = { pickingDay = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
    confirmDay?.let { d ->
        AlertDialog(
            onDismissRequest = { confirmDay = null },
            title = { Text("Delete ${d.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy"))}?") },
            text = { Text("All visits, trips and GPS points from that day are removed from this phone. You can put it back for 30 days, under Recently changed. To remove it for good before then, clear that list.") },
            confirmButton = { TextButton(onClick = {
                vm.io {
                    vm.repo.deleteDay(vm.startOf(d), vm.startOf(d.plusDays(1))); app.lifedata.processing.Weather.forget(context)
                    message = "Deleted ${d.format(DateTimeFormatter.ofPattern("d MMM yyyy"))}."
                }
                confirmDay = null
            }) { Text("Delete", color = Danger) } },
            dismissButton = { TextButton(onClick = { confirmDay = null }) { Text("Cancel") } },
        )
    }
    if (wipe) {
        var typed by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { wipe = false },
            title = { Text("Delete all data?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Every place, visit, trip, goal and GPS point is removed from this phone. Copies in Dropbox are not touched. Type DELETE to confirm.")
                    OutlinedTextField(typed, { typed = it }, singleLine = true)
                }
            },
            confirmButton = { TextButton(enabled = typed.trim() == "DELETE", onClick = {
                vm.io {
                    vm.repo.deleteEverything(); DropboxSync(context).dataDeleted(); app.lifedata.sync.OlderDaysWorker.stop(context); app.lifedata.feed.FeedPrefs(context).placesDeleted(); app.lifedata.connect.SleepSync.forget(context); vm.disconnectEarly(); vm.setSleepApart(false); app.lifedata.processing.Weather.forget(context)
                    message = "All data deleted."
                }
                wipe = false
            }) { Text("Delete everything", color = Danger) } },
            dismissButton = { TextButton(onClick = { wipe = false }) { Text("Cancel") } },
        )
    }
}
