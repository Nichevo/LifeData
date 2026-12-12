package app.lifedata.connect

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.core.content.ContextCompat
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import app.lifedata.ui.Card
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.Quiet
import app.lifedata.ui.SectionLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/** Something that happened, from another app, shown beside your places. */
data class Happening(val title: String, val startMs: Long, val endMs: Long, val source: String)

object HealthData {
    val permissions = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
    )

    fun available(context: Context) = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    suspend fun granted(context: Context): Boolean = available(context) &&
        runCatching { HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions().containsAll(permissions) }.getOrDefault(false)

    suspend fun steps(context: Context, startMs: Long, endMs: Long): Long? = runCatching {
        val r = HealthConnectClient.getOrCreate(context).aggregate(
            AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(Instant.ofEpochMilli(startMs), Instant.ofEpochMilli(endMs)))
        )
        r[StepsRecord.COUNT_TOTAL]
    }.getOrNull()

    suspend fun workouts(context: Context, startMs: Long, endMs: Long): List<Happening> = runCatching {
        HealthConnectClient.getOrCreate(context).readRecords(
            ReadRecordsRequest(ExerciseSessionRecord::class, TimeRangeFilter.between(Instant.ofEpochMilli(startMs), Instant.ofEpochMilli(endMs)))
        ).records.map { s ->
            val type = ExerciseSessionRecord.EXERCISE_TYPE_INT_TO_STRING_MAP[s.exerciseType]?.replace('_', ' ')?.replaceFirstChar { it.uppercase() } ?: "Workout"
            Happening(s.title?.takeIf { it.isNotBlank() } ?: type, s.startTime.toEpochMilli(), s.endTime.toEpochMilli(), "Health Connect")
        }
    }.getOrDefault(emptyList())
}

object CalendarData {
    fun allowed(context: Context) = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Timed events (not all-day ones) between the two times, from every calendar on the phone. */
    fun events(context: Context, startMs: Long, endMs: Long): List<Happening> {
        if (!allowed(context)) return emptyList()
        val out = mutableListOf<Happening>()
        val proj = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY)
        runCatching {
            CalendarContract.Instances.query(context.contentResolver, proj, startMs, endMs)?.use { c ->
                while (c.moveToNext()) {
                    if (c.getInt(3) == 1) continue
                    out += Happening(c.getString(0) ?: "Event", c.getLong(1), c.getLong(2), "Calendar")
                }
            }
        }
        return out.sortedBy { it.startMs }
    }
}

/** Everything from other apps that overlaps a time span. */
suspend fun happenings(context: Context, startMs: Long, endMs: Long): List<Happening> = withContext(Dispatchers.IO) {
    val hc = if (HealthData.granted(context)) HealthData.workouts(context, startMs, endMs) else emptyList()
    (hc + CalendarData.events(context, startMs, endMs)).sortedBy { it.startMs }
}

/** Under a visit: calendar events and workouts that happened while you were there. */
@Composable
fun VisitHappenings(startMs: Long, endMs: Long) {
    val context = LocalContext.current
    var list by remember(startMs, endMs) { mutableStateOf<List<Happening>>(emptyList()) }
    LaunchedEffect(startMs, endMs) { list = happenings(context, startMs, endMs) }
    val zone = ZoneId.systemDefault()
    list.forEach { h ->
        Text("${if (h.source == "Calendar") "Calendar" else "Workout"}: ${h.title}, ${Fmt.clock(h.startMs, zone)} to ${Fmt.clock(h.endMs, zone)}", color = Ink, fontSize = 13.sp)
    }
}

/** On Today: steps, workouts and calendar events for the day. */
@Composable
fun DayHappenings(startMs: Long, endMs: Long) {
    val context = LocalContext.current
    var steps by remember(startMs) { mutableStateOf<Long?>(null) }
    var list by remember(startMs) { mutableStateOf<List<Happening>>(emptyList()) }
    LaunchedEffect(startMs, endMs) {
        steps = if (HealthData.granted(context)) HealthData.steps(context, startMs, endMs) else null
        list = happenings(context, startMs, endMs)
    }
    if (steps == null && list.isEmpty()) return
    val zone = ZoneId.systemDefault()
    SectionLabel("From your other apps")
    Card {
        Column(Modifier.padding(14.dp)) {
            steps?.let { Text("%,d steps".format(it), color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
            list.forEach { h ->
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Text(h.title, Modifier.weight(1f), color = Ink, fontSize = 14.sp)
                    Text("${Fmt.clock(h.startMs, zone)}, ${Fmt.duration(h.endMs - h.startMs)}", color = Quiet, fontSize = 12.5.sp)
                }
            }
        }
    }
}

/** On Your data: connect Health Connect and the calendar. */
@Composable
fun ConnectionsSection() {
    val context = LocalContext.current
    var hcOk by remember { mutableStateOf(false) }
    var calOk by remember { mutableStateOf(CalendarData.allowed(context)) }
    LaunchedEffect(Unit) { hcOk = HealthData.granted(context) }
    val hcAsk = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { hcOk = it.containsAll(HealthData.permissions) }
    val calAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { calOk = it }

    SectionLabel("Connections")
    Card {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Health Connect", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(
                    when {
                        !HealthData.available(context) -> "Not available on this phone"
                        hcOk -> "Connected: steps and workouts show on Today and on visits"
                        else -> "Show steps and workouts beside your places (read only)"
                    }, color = Quiet, fontSize = 12.5.sp,
                )
            }
            if (HealthData.available(context) && !hcOk) OutlinedButton(onClick = { hcAsk.launch(HealthData.permissions) }) { Text("Connect") }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Calendar", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(if (calOk) "Connected: events show beside the visits they happened at" else "Show calendar events beside your visits (read only)", color = Quiet, fontSize = 12.5.sp)
            }
            if (!calOk) OutlinedButton(onClick = { calAsk.launch(Manifest.permission.READ_CALENDAR) }) { Text("Connect") }
        }
    }
}
