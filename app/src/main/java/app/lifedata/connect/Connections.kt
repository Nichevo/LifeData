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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.core.content.ContextCompat
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import app.lifedata.core.DayGlance
import app.lifedata.core.Sleep
import app.lifedata.core.Span
import app.lifedata.ui.Card
import app.lifedata.ui.Fmt
import app.lifedata.ui.Ink
import app.lifedata.ui.MainViewModel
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

    /** Asked for separately so people who connected before sleep was added stay connected. */
    val sleepPermission = HealthPermission.getReadPermission(SleepSessionRecord::class)

    fun available(context: Context) = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    suspend fun granted(context: Context): Boolean = available(context) &&
        runCatching { HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions().containsAll(permissions) }.getOrDefault(false)

    suspend fun sleepGranted(context: Context): Boolean = available(context) &&
        runCatching { sleepPermission in HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions() }.getOrDefault(false)

    /** Time asleep in the sleeps you woke from between the two times, leaving out time awake in bed. */
    suspend fun sleepMs(context: Context, startMs: Long, endMs: Long): Long? = runCatching {
        val sleeps = HealthConnectClient.getOrCreate(context).readRecords(
            ReadRecordsRequest(SleepSessionRecord::class, TimeRangeFilter.between(Instant.ofEpochMilli(startMs - 18 * 3_600_000L), Instant.ofEpochMilli(endMs)))
        ).records.filter { it.endTime.toEpochMilli() in startMs until endMs }
        DayGlance.unionMs(sleeps.flatMap { asleep(it) }.map { it.startMs to it.endMs }).takeIf { it > 0 }
    }.getOrNull()

    /** Reads further back than 30 days, and while LifeData is closed. Not every phone's Health Connect can. */
    fun sleepExtras(context: Context): Set<String> = runCatching {
        val features = HealthConnectClient.getOrCreate(context).features
        buildSet {
            if (features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE) add(HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY)
            if (features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE) add(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND)
        }
    }.getOrDefault(emptySet())

    suspend fun allows(context: Context, permission: String): Boolean = available(context) &&
        runCatching { permission in HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions() }.getOrDefault(false)

    /** Every sleep that began between the two times. Throws if it can't be read. */
    suspend fun sleeps(context: Context, startMs: Long, endMs: Long): List<Sleep.Session> {
        val out = mutableListOf<Sleep.Session>()
        var page: String? = null
        do {
            val r = HealthConnectClient.getOrCreate(context).readRecords(
                ReadRecordsRequest(SleepSessionRecord::class, TimeRangeFilter.between(Instant.ofEpochMilli(startMs), Instant.ofEpochMilli(endMs)), pageToken = page))
            r.records.mapTo(out) { Sleep.Session(Span(it.startTime.toEpochMilli(), it.endTime.toEpochMilli()), asleep(it)) }
            page = r.pageToken
        } while (!page.isNullOrEmpty())
        return out
    }

    private val awake = setOf(SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED)
    private fun asleep(s: SleepSessionRecord): List<Span> =
        if (s.stages.isEmpty()) listOf(Span(s.startTime.toEpochMilli(), s.endTime.toEpochMilli()))
        else s.stages.filter { it.stage !in awake }.map { Span(it.startTime.toEpochMilli(), it.endTime.toEpochMilli()) }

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

    /** Timed events (not all-day ones) you didn't turn down, between the two times, from every calendar on the phone. */
    fun events(context: Context, startMs: Long, endMs: Long): List<Happening> {
        if (!allowed(context)) return emptyList()
        val out = mutableListOf<Happening>()
        val proj = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.STATUS, CalendarContract.Instances.SELF_ATTENDEE_STATUS)
        runCatching {
            CalendarContract.Instances.query(context.contentResolver, proj, startMs, endMs)?.use { c ->
                while (c.moveToNext()) {
                    if (c.getInt(3) == 1) continue
                    // Called off, or you said no.
                    if (!c.isNull(4) && c.getInt(4) == CalendarContract.Instances.STATUS_CANCELED || c.getInt(5) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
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

/** On Today: steps, sleep, workouts and calendar events for the day. */
@Composable
fun DayHappenings(startMs: Long, endMs: Long) {
    val context = LocalContext.current
    var steps by remember(startMs) { mutableStateOf<Long?>(null) }
    var sleep by remember(startMs) { mutableStateOf<Long?>(null) }
    var list by remember(startMs) { mutableStateOf<List<Happening>>(emptyList()) }
    LaunchedEffect(startMs, endMs) {
        steps = if (HealthData.granted(context)) HealthData.steps(context, startMs, endMs) else null
        sleep = if (HealthData.sleepGranted(context)) HealthData.sleepMs(context, startMs, endMs) else null
        list = happenings(context, startMs, endMs)
    }
    if (steps == null && sleep == null && list.isEmpty()) return
    val zone = ZoneId.systemDefault()
    SectionLabel("From your other apps")
    Card {
        Column(Modifier.padding(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(steps?.let { "%,d steps".format(it) } ?: "", Modifier.weight(1f), color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                sleep?.let { Text("Slept ${Fmt.duration(it)}", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
            }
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
fun ConnectionsSection(vm: MainViewModel) {
    val context = LocalContext.current
    val apart by vm.sleepApart.collectAsState()
    val asleep by vm.asleep.collectAsState()
    var extrasOk by remember { mutableStateOf(true) }
    var hcOk by remember { mutableStateOf(false) }
    var calOk by remember { mutableStateOf(CalendarData.allowed(context)) }
    var sleepOk by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { hcOk = HealthData.granted(context); sleepOk = HealthData.sleepGranted(context); extrasOk = HealthData.sleepExtras(context).all { HealthData.allows(context, it) } }
    val hcAsk = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        hcOk = hcOk || it.containsAll(HealthData.permissions); sleepOk = sleepOk || HealthData.sleepPermission in it
        extrasOk = extrasOk || it.containsAll(HealthData.sleepExtras(context)); vm.syncSleep()
    }
    val calAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { calOk = it }

    SectionLabel("Connections")
    Card {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Health Connect", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(
                    when {
                        !HealthData.available(context) -> "Not available on this phone"
                        hcOk && sleepOk -> "Connected: steps, sleep and workouts show on Today and on visits"
                        hcOk -> "Connected for steps and workouts. Add sleep to show it on Today"
                        else -> "Show steps, sleep and workouts beside your places (read only)"
                    }, color = Quiet, fontSize = 12.5.sp,
                )
            }
            if (HealthData.available(context) && !(hcOk && sleepOk)) OutlinedButton(onClick = { hcAsk.launch(HealthData.permissions + HealthData.sleepPermission + HealthData.sleepExtras(context)) }) { Text(if (hcOk) "Add sleep" else "Connect") }
        }
        if (sleepOk) Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Show sleep apart from Home", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text("On Today, Trends and the widgets. Nights with no sleep recorded stay as they are." +
                        (asleep.firstOrNull()?.takeIf { apart }?.let { " Sleep is known from ${Fmt.date(it.wokeMs, ZoneId.systemDefault())}." } ?: ""), color = Quiet, fontSize = 12.5.sp)
                }
                Switch(apart, { vm.setSleepApart(it) })
            }
            if (apart && !extrasOk) TextButton(onClick = { hcAsk.launch(HealthData.sleepExtras(context)) }, contentPadding = PaddingValues(0.dp)) { Text("Allow older nights, and updates while LifeData is closed") }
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
