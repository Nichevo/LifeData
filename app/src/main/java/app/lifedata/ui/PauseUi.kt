package app.lifedata.ui

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lifedata.R
import app.lifedata.core.PauseTimes
import app.lifedata.tracking.PauseTile
import app.lifedata.tracking.Pausing
import java.time.ZonedDateTime

/** How long to pause for, opened by the Quick Settings button over whatever you were doing. */
class PauseActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(colorScheme = lifeDataColors()) { PauseDialog(onDismiss = ::finish) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PauseDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val now = remember { ZonedDateTime.now().withSecond(0).withNano(0) }
    val choices = remember { PauseTimes.choices(now) }
    // Null is a time you pick.
    var picked by remember { mutableStateOf<PauseTimes.Choice?>(choices[choices.size - 2].first) }
    var picking by remember { mutableStateOf(false) }
    var own by remember { mutableStateOf<ZonedDateTime?>(null) }
    fun until(at: ZonedDateTime) = "until " + Fmt.until(at.toInstant().toEpochMilli(), now.zone, now.toInstant().toEpochMilli())

    @Composable
    fun Choice(name: String, at: String, selected: Boolean, onClick: () -> Unit) = Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick)
        Text(name, Modifier.weight(1f), color = Ink, fontSize = 15.sp)
        Text(at, color = Quiet, fontSize = 13.sp)
    }

    if (picking) {
        val state = rememberTimePickerState(initialHour = own?.hour ?: now.plusHours(2).hour, initialMinute = own?.minute ?: 0, is24Hour = DateFormat.is24HourFormat(context))
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Start again at") },
            text = { TimePicker(state) },
            confirmButton = { TextButton(onClick = { own = PauseTimes.next(now, state.hour, state.minute); picked = null; picking = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pause recording") },
        text = {
            Column {
                choices.forEach { (c, at) ->
                    Choice(when (c) { PauseTimes.Choice.HOUR -> "For 1 hour"; PauseTimes.Choice.TONIGHT -> "Until tonight"; PauseTimes.Choice.TOMORROW -> "Until tomorrow" },
                        if (c == PauseTimes.Choice.TOMORROW) "until " + Fmt.clock(at.toInstant().toEpochMilli(), now.zone) else until(at), picked == c) { picked = c }
                }
                Choice("Until a time I pick", own?.let(::until) ?: "", picked == null) { picking = true }
                Text("Nothing is recorded until then. It starts again by itself.", Modifier.padding(top = 8.dp), color = Quiet, fontSize = 12.5.sp)
            }
        },
        confirmButton = {
            Button(onClick = {
                val at = choices.firstOrNull { it.first == picked }?.second ?: own
                // The dialog can have been left open a while.
                at?.toInstant()?.toEpochMilli()?.takeIf { it > System.currentTimeMillis() }?.let { Pausing.pause(context.applicationContext, it) }
                onDismiss()
            }) { Text("Pause") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** On Today and Timeline while recording is paused. */
@Composable
fun PausedBanner(vm: MainViewModel) {
    val context = LocalContext.current
    val until by Pausing.untilMs.collectAsState()
    if (until == 0L) return
    Row(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).background(Color(0xFFFFE9BF), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Paused until " + Fmt.until(until, vm.zone), color = Color(0xFF4A3200), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("Nothing is recorded. It starts again by itself.", color = Color(0xFF6B4E10), fontSize = 12.5.sp)
        }
        OutlinedButton(onClick = { Pausing.resume(context.applicationContext) }) { Text("Resume") }
    }
}

/** Asks Android to put the button in Quick Settings. Before Android 13 you have to add it there yourself. */
fun addPauseTile(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < 33) return false
    context.getSystemService(StatusBarManager::class.java).requestAddTileService(
        ComponentName(context, PauseTile::class.java), "LifeData", Icon.createWithResource(context, R.drawable.ic_notification), context.mainExecutor, {},
    )
    return true
}
