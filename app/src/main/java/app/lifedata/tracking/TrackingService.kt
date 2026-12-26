package app.lifedata.tracking

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import app.lifedata.LifeDataApp
import app.lifedata.widget.WidgetUpdater
import app.lifedata.R
import app.lifedata.core.Geo
import app.lifedata.data.GpsOnEntity
import app.lifedata.data.OutageEntity
import app.lifedata.data.PointEntity
import app.lifedata.feed.Signals
import app.lifedata.ui.Fmt
import app.lifedata.ui.MainActivity
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionRequest
import com.google.android.gms.location.DetectedActivity
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import app.lifedata.core.Area
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.ZoneId

/**
 * The battery-friendly recorder.
 *
 * MOVING: high-accuracy GPS every ~15 s, delivered in batches.
 * STILL:  GPS off. A geofence around where you are, plus Android's low-power motion sensor,
 *         wake us when you leave. A cheap Wi-Fi/cell fix every 15 minutes keeps the visit honest.
 */
class TrackingService : LifecycleService() {
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private val geofencing by lazy { LocationServices.getGeofencingClient(this) }
    private val prefs by lazy { TrackingPrefs(this) }
    private val app get() = application as LifeDataApp

    /** Recent fixes used to notice "we've stopped" even without an activity transition. */
    private val recent = ArrayDeque<Location>()

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val locs = result.locations
            store(locs)
            if (locs.isEmpty()) return
            lastHeardMs = SystemClock.elapsedRealtime()
            prefs.lastSeenMs = System.currentTimeMillis()
            locs.forEach { recent.addLast(it) }
            while (recent.size > 60) recent.removeFirst()
            if (prefs.mode == MODE_MOVING && looksStopped()) goStill(locs.last())
            else if (prefs.mode == MODE_MOVING) locs.last().let { app.appScope.launch { Signals.moving(this@TrackingService, it.latitude, it.longitude, it.accuracy) } }
            else if (prefs.mode == MODE_STILL) {
                // The geofence and motion sensor can both miss you leaving; the check-in fix doesn't.
                if (hasLeft(locs.last())) goMoving() else refreshStay()
            }
        }
    }

    private fun store(locs: List<Location>) = app.appScope.launch {
        app.db.points().insertAll(locs.map {
            PointEntity(timeMs = it.time, lat = it.latitude, lon = it.longitude, accuracyM = it.accuracy,
                speedMps = if (it.hasSpeed()) it.speed else null,
                altitudeM = when {
                    android.os.Build.VERSION.SDK_INT >= 34 && it.hasMslAltitude() -> it.mslAltitudeMeters.toFloat()
                    it.hasAltitude() -> it.altitude.toFloat()
                    else -> null
                })
        })
    }

    /** Where the current stay is, while still. */
    private var stay: Location? = null
    /** When a fix last arrived (or moving began), in time since boot. */
    private var lastHeardMs = 0L
    /** Set while waiting for a single fix to settle on. */
    private var settling: CancellationTokenSource? = null

    /**
     * While moving, fixes only arrive every 15 m, so once you've parked or sat down nothing more
     * comes and nothing would notice. This looks in now and then, and settles if it's gone quiet.
     */
    private val quietCheck: AlarmManager.OnAlarmListener = AlarmManager.OnAlarmListener {
        if (prefs.mode == MODE_MOVING) {
            if (SystemClock.elapsedRealtime() - lastHeardMs >= QUIET_MS) settle()
            scheduleQuietCheck()
        }
    }

    private fun scheduleQuietCheck() {
        getSystemService(AlarmManager::class.java).setWindow(
            AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 5 * 60_000L, 5 * 60_000L, "lifedata-quiet", quietCheck, Handler(Looper.getMainLooper()),
        )
    }

    /** Set once recording is really under way, not just asked for. */
    private var recording = false
    private var savingOutage: Job? = null

    /** Notes the time since the recorder last ran, whether you switched it off or Android stopped it. */
    private fun started() {
        if (recording) return
        recording = true
        // Left over from being stopped while on the move: GPS went off about when it was last heard from.
        gpsOff(prefs.lastSeenMs)
        val since = listOf(prefs.lastSeenMs, prefs.locationOffMs).filter { it > 0 }.minOrNull() ?: 0L
        prefs.locationOffMs = 0
        if (locationOn(this)) backSince(since)
        else prefs.locationOffMs = since.takeIf { it > 0 } ?: System.currentTimeMillis()
        ContextCompat.registerReceiver(this, locationSwitch, IntentFilter(LocationManager.MODE_CHANGED_ACTION), ContextCompat.RECEIVER_EXPORTED)
        RecorderCheck.clear(this)
    }

    /** Fixes can arrive again after none could since [ms]. */
    private fun backSince(ms: Long) {
        val now = System.currentTimeMillis()
        if (ms > 0 && now - ms >= OUTAGE_MS) savingOutage = app.appScope.launch { app.db.outages().insert(OutageEntity(startMs = ms, endMs = now)) }
        prefs.lastSeenMs = now
    }

    /**
     * Location switched off in the phone's settings leaves the recorder running with nothing arriving.
     * That time is noted just as if it had been stopped, so it isn't taken for staying put.
     */
    private val locationSwitch = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!recording) return
            val off = prefs.locationOffMs
            if (!locationOn(context)) { if (off == 0L) prefs.locationOffMs = System.currentTimeMillis() }
            else if (off > 0) {
                prefs.locationOffMs = 0
                backSince(off)
                RecorderCheck.clear(context)
                // Where you are now may be nowhere near where you were.
                recent.clear()
                settle()
            }
        }
    }

    /** Notes how long GPS was on, for the recording health page. */
    private fun gpsOff(at: Long) {
        val since = prefs.gpsOnMs
        prefs.gpsOnMs = 0
        if (since in 1 until at) app.appScope.launch { app.db.gpsOn().insert(GpsOnEntity(startMs = since, endMs = at)) }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        alive = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } catch (e: RuntimeException) {
            // Permission was taken away, or Android won't allow it from the background just now.
            // Recording stays switched on, and starts again when it next can.
            Log.w("LifeData", "Couldn't start recording", e)
            stopSelf()
            return START_NOT_STICKY
        }
        prefs.enabled = true
        act(intent)
        return START_STICKY
    }

    private fun act(intent: Intent?) {
        val resumed = when {
            intent?.action == ACTION_PAUSE -> { pause(intent.getLongExtra(UNTIL, 0)); return }
            // Woken by something else, or by the alarm for a pause that's since been made longer.
            intent?.action != ACTION_RESUME && prefs.paused -> { holdPause(); return }
            else -> resume()
        }
        started()
        when (intent?.action) {
            ACTION_MOVING -> goMoving()
            ACTION_STILL -> settle()
            else -> {
                registerActivityTransitions()
                // After a pause you could be anywhere, but you're more likely sitting down than on the move.
                if (resumed || prefs.mode == MODE_STILL) settle() else goMoving()
            }
        }
    }

    /** Stops everything until [untilMs], or changes when the pause you're in ends. */
    private fun pause(untilMs: Long) {
        val now = System.currentTimeMillis()
        if (untilMs <= now) return
        // Just started for this: note what was missed before it, as for any other start.
        if (prefs.pausedUntilMs == 0L) started()
        val here = stay?.takeIf { prefs.mode == MODE_STILL }
        prefs.pausedUntilMs = untilMs
        if (recording) {
            // Location was already off: the time before the pause was missed.
            val off = prefs.locationOffMs
            if (off > 0) { prefs.locationOffMs = 0; backSince(off) }
            stopRecording(now)
        }
        // If the phone is off when the pause ends, what's missed counts from then.
        prefs.lastSeenMs = untilMs
        Pausing.inTurn(app) {
            // You're still here as the pause begins, so the visit lasts until now.
            if (here != null) app.db.points().insertAll(listOf(PointEntity(timeMs = now - 1, lat = here.latitude, lon = here.longitude, accuracyM = here.accuracy, speedMps = 0f)))
            app.db.beginPause(now, untilMs)
            app.processor.processWindow(prefs.lastProcessedMs.takeIf { it > 0 } ?: (now - 24 * 3_600_000L), now)
            prefs.lastProcessedMs = now
            WidgetUpdater.updateAll(this@TrackingService)
        }
        holdPause()
    }

    private fun holdPause() {
        // Android's own wake-ups can be up to a quarter of an hour late when the phone lies unused.
        getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, prefs.pausedUntilMs, pauseOver())
        pauseChanged()
    }

    /** You asked, or the time is up. [started] and what follows it switch everything on again. False if it wasn't paused. */
    private fun resume(): Boolean {
        val until = prefs.pausedUntilMs
        if (until == 0L) return false
        val now = System.currentTimeMillis()
        getSystemService(AlarmManager::class.java).cancel(pauseOver())
        prefs.pausedUntilMs = 0
        prefs.resumedMs = now
        prefs.lastSeenMs = minOf(until, now)
        if (now < until) savingOutage = Pausing.inTurn(app) { app.db.endPause(now) }
        pauseChanged()
        return true
    }

    private fun pauseChanged() {
        Pausing.load(this)
        PauseTile.refresh(this)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
    }

    private fun pauseOver() = PendingIntent.getBroadcast(this, 4, Intent(this, TrackingReceiver::class.java).setAction(TrackingReceiver.ACTION_PAUSE_OVER), PendingIntent.FLAG_IMMUTABLE)

    /**
     * Goes still at the latest fix, or asks for one if that's too old to trust (or there is none,
     * as after a restart). Only when nothing can be found does it fall back to full GPS.
     */
    @SuppressLint("MissingPermission")
    private fun settle() {
        lastFix()?.takeIf { System.currentTimeMillis() - it.time <= FRESH_MS }?.let { goStill(it); return }
        settling?.cancel()
        val asked = CancellationTokenSource().also { settling = it }
        fused.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, asked.token).addOnCompleteListener { task ->
            if (settling !== asked) return@addOnCompleteListener // you moved off while it was looking
            settling = null
            val at = if (task.isSuccessful) task.result else null
            if (at != null) { recent.addLast(at); store(listOf(at)) }
            (at ?: lastFix())?.let { goStill(it) } ?: goMoving()
        }
    }

    private fun hasLeft(now: Location): Boolean {
        val from = stay ?: return false
        return now.accuracy <= 150f && now.distanceTo(from) > LEFT_M + now.accuracy
    }

    private fun stopSettling() { settling?.cancel(); settling = null }

    @SuppressLint("MissingPermission")
    private fun goMoving() {
        stopSettling()
        stay = null
        lastHeardMs = SystemClock.elapsedRealtime()
        scheduleQuietCheck()
        prefs.mode = MODE_MOVING
        if (prefs.gpsOnMs == 0L) prefs.gpsOnMs = System.currentTimeMillis()
        recent.clear()
        geofencing.removeGeofences(geofencePendingIntent())
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 15_000)
            .setMinUpdateDistanceMeters(15f)
            .setMaxUpdateDelayMillis(120_000) // batch to save battery
            .build()
        fused.removeLocationUpdates(callback)
        fused.requestLocationUpdates(req, callback, Looper.getMainLooper())
    }

    @SuppressLint("MissingPermission")
    private fun goStill(at: Location) {
        stopSettling()
        stay = at
        getSystemService(AlarmManager::class.java).cancel(quietCheck)
        prefs.mode = MODE_STILL
        gpsOff(System.currentTimeMillis())
        fused.removeLocationUpdates(callback)
        // A cheap Wi-Fi/cell fix every 15 minutes is the heartbeat that says "still here".
        val cheap = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 15 * 60_000L)
            .setMinUpdateIntervalMillis(10 * 60_000L)
            .build()
        fused.requestLocationUpdates(cheap, callback, Looper.getMainLooper())
        // Inside a place with zones (a desk at work, say), check in every 4 minutes instead, so
        // time in each zone is measured more finely. Still Wi-Fi/cell based, so light on battery.
        app.appScope.launch {
            val zoned = app.db.places().allNow().any { p ->
                p.zones != null && Area.decode(p.area)?.let { Area.contains(it, at.latitude, at.longitude) } == true
            }
            if (zoned && recording && prefs.mode == MODE_STILL) {
                val finer = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 4 * 60_000L).setMinUpdateIntervalMillis(3 * 60_000L).build()
                fused.removeLocationUpdates(callback)
                fused.requestLocationUpdates(finer, callback, Looper.getMainLooper())
            }
        }
        val fence = Geofence.Builder()
            .setRequestId("here")
            .setCircularRegion(at.latitude, at.longitude, 150f)
            .setExpirationDuration(Geofence.NEVER_EXPIRE)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_EXIT)
            .build()
        val req = GeofencingRequest.Builder().setInitialTrigger(0).addGeofence(fence).build()
        geofencing.addGeofences(req, geofencePendingIntent())
        // We've just arrived somewhere: turn the morning's points into visits and trips.
        app.appScope.launch {
            savingOutage?.join()
            val now = System.currentTimeMillis()
            val from = prefs.lastProcessedMs.takeIf { it > 0 } ?: (now - 24 * 3_600_000L)
            app.processor.processWindow(from, now)
            prefs.lastProcessedMs = now
            Signals.settled(this@TrackingService)
            HomeWorkAsk.check(this@TrackingService)
            WidgetUpdater.updateAll(this@TrackingService)
            app.namer.nameAll()
        }
    }

    /** While staying put, re-run detection now and then so the current visit keeps growing. */
    private fun refreshStay() {
        val now = System.currentTimeMillis()
        if (now - prefs.lastProcessedMs < 10 * 60_000L) return
        app.appScope.launch {
            app.processor.processWindow(prefs.lastProcessedMs.takeIf { it > 0 } ?: (now - 24 * 3_600_000L), now)
            prefs.lastProcessedMs = now
            Signals.settled(this@TrackingService)
            HomeWorkAsk.check(this@TrackingService)
            WidgetUpdater.updateAll(this@TrackingService)
        }
    }

    /** True when the last 5 minutes of fixes all sit within 80 m of each other. */
    private fun looksStopped(): Boolean {
        val last = recent.lastOrNull() ?: return false
        val window = recent.filter { last.time - it.time <= 5 * 60_000L }
        if (window.isEmpty() || last.time - window.first().time < 4 * 60_000L) return false
        return window.all { Geo.distanceM(it.latitude, it.longitude, last.latitude, last.longitude) <= 80 }
    }

    @SuppressLint("MissingPermission")
    private fun registerActivityTransitions() {
        if (activityPermissionOk()) {
            val types = listOf(DetectedActivity.STILL, DetectedActivity.WALKING, DetectedActivity.RUNNING,
                DetectedActivity.ON_BICYCLE, DetectedActivity.IN_VEHICLE)
            val transitions = types.flatMap { t ->
                listOf(
                    ActivityTransition.Builder().setActivityType(t).setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_ENTER).build(),
                    ActivityTransition.Builder().setActivityType(t).setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_EXIT).build(),
                )
            }
            ActivityRecognition.getClient(this)
                .requestActivityTransitionUpdates(ActivityTransitionRequest(transitions), activityPendingIntent())
        }
    }

    private fun activityPermissionOk() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    private fun lastFix(): Location? = recent.lastOrNull()

    private fun stopEverything() {
        fused.removeLocationUpdates(callback)
        geofencing.removeGeofences(geofencePendingIntent())
        removeActivityTransitions()
    }

    @SuppressLint("MissingPermission")
    private fun removeActivityTransitions() {
        if (activityPermissionOk()) ActivityRecognition.getClient(this).removeActivityTransitionUpdates(activityPendingIntent())
    }

    /** Nothing more is recorded or woken for, but the recorder itself stays. */
    private fun stopRecording(now: Long) {
        recording = false
        gpsOff(now)
        unregisterReceiver(locationSwitch)
        stopSettling()
        getSystemService(AlarmManager::class.java).cancel(quietCheck)
        stopEverything()
        recent.clear()
        stay = null
        RecorderCheck.clear(this)
    }

    override fun onDestroy() {
        running = false
        alive = null
        if (recording) {
            gpsOff(System.currentTimeMillis())
            prefs.lastSeenMs = System.currentTimeMillis()
            unregisterReceiver(locationSwitch)
        }
        stopSettling()
        getSystemService(AlarmManager::class.java).cancel(quietCheck)
        if (!prefs.enabled) getSystemService(AlarmManager::class.java).cancel(pauseOver())
        fused.removeLocationUpdates(callback)
        // Switched off, rather than stopped by Android: stop the wake-ups too.
        if (!prefs.enabled) stopEverything()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this, 0, MainActivity.intent(this), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, LifeDataApp.CHANNEL_TRACKING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (prefs.paused) "Paused until " + Fmt.until(prefs.pausedUntilMs, ZoneId.systemDefault()) else getString(R.string.notification_recording))
            .apply {
                if (prefs.paused) addAction(0, "Resume", PendingIntent.getForegroundService(this@TrackingService, 5, Intent(this@TrackingService, TrackingService::class.java).setAction(ACTION_RESUME), PendingIntent.FLAG_IMMUTABLE))
            }
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    private fun geofencePendingIntent() = PendingIntent.getBroadcast(
        this, 1, Intent(this, TrackingReceiver::class.java).setAction(TrackingReceiver.ACTION_GEOFENCE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    private fun activityPendingIntent() = PendingIntent.getBroadcast(
        this, 2, Intent(this, TrackingReceiver::class.java).setAction(TrackingReceiver.ACTION_ACTIVITY),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    companion object {
        const val NOTIFICATION_ID = 1
        const val MODE_MOVING = "MOVING"
        const val MODE_STILL = "STILL"
        const val ACTION_MOVING = "app.lifedata.MOVING"
        const val ACTION_STILL = "app.lifedata.STILL"
        const val ACTION_PAUSE = "app.lifedata.PAUSE"
        const val ACTION_RESUME = "app.lifedata.RESUME"
        /** With [ACTION_PAUSE]: when it ends. */
        const val UNTIL = "until"
        /** No fix for this long while moving means you've stopped. */
        private const val QUIET_MS = 8 * 60_000L
        /** A fix older than this may not be where you are any more. */
        private const val FRESH_MS = 3 * 60_000L
        /** A check-in fix this far from the stay means you've left. */
        private const val LEFT_M = 200f
        /** Off for less than this is just a restart. */
        private const val OUTAGE_MS = 20 * 60_000L

        /** Whether the recorder is alive in this process. */
        @Volatile var running = false
            private set

        @SuppressLint("StaticFieldLeak") // cleared in onDestroy
        private var alive: TrackingService? = null

        /** Hands [intent] to the recorder if it's running, which Android can't refuse. Main thread only. */
        internal fun tell(intent: Intent): Boolean = alive?.act(intent) != null

        /** Whether Location is switched on in the phone's settings. */
        fun locationOn(context: Context) = context.getSystemService(LocationManager::class.java).isLocationEnabled

        fun hasPermission(context: Context) =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

        /** Starts or nudges the recorder. Returns false if location isn't allowed, or Android refuses for now. */
        fun start(context: Context, action: String? = null): Boolean {
            if (!hasPermission(context)) return false
            return try {
                ContextCompat.startForegroundService(context, Intent(context, TrackingService::class.java).setAction(action))
                true
            } catch (e: RuntimeException) {
                Log.w("LifeData", "Couldn't start recording", e)
                false
            }
        }

        fun stop(context: Context) {
            TrackingPrefs(context).enabled = false
            Pausing.forget(context)
            context.stopService(Intent(context, TrackingService::class.java))
        }
    }
}
