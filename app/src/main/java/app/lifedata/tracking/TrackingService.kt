package app.lifedata.tracking

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import app.lifedata.LifeDataApp
import app.lifedata.widget.WidgetUpdater
import app.lifedata.R
import app.lifedata.core.Geo
import app.lifedata.data.PointEntity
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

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
            lifecycleScope.launch(Dispatchers.IO) {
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
            locs.forEach { recent.addLast(it) }
            while (recent.size > 60) recent.removeFirst()
            if (prefs.mode == MODE_MOVING && looksStopped()) goStill(locs.last())
            else if (prefs.mode == MODE_STILL) refreshStay()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (!hasLocationPermission()) { stopSelf(); return START_NOT_STICKY }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        prefs.enabled = true
        when (intent?.action) {
            ACTION_MOVING -> goMoving()
            ACTION_STILL -> lastFix()?.let { goStill(it) } ?: goMoving()
            ACTION_STOP -> { stopEverything(); stopSelf(); return START_NOT_STICKY }
            else -> {
                registerActivityTransitions()
                if (prefs.mode == MODE_STILL) lastFix()?.let { goStill(it) } ?: goMoving() else goMoving()
            }
        }
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun goMoving() {
        prefs.mode = MODE_MOVING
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
        prefs.mode = MODE_STILL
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
                p.zones != null && app.lifedata.core.Area.decode(p.area)?.let { app.lifedata.core.Area.contains(it, at.latitude, at.longitude) } == true
            }
            if (zoned && prefs.mode == MODE_STILL) {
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
            val now = System.currentTimeMillis()
            val from = prefs.lastProcessedMs.takeIf { it > 0 } ?: (now - 24 * 3_600_000L)
            app.processor.processWindow(from, now)
            prefs.lastProcessedMs = now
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
        prefs.enabled = false
        fused.removeLocationUpdates(callback)
        geofencing.removeGeofences(geofencePendingIntent())
        removeActivityTransitions()
    }

    @SuppressLint("MissingPermission")
    private fun removeActivityTransitions() {
        if (activityPermissionOk()) ActivityRecognition.getClient(this).removeActivityTransitionUpdates(activityPendingIntent())
    }

    override fun onDestroy() {
        fused.removeLocationUpdates(callback)
        super.onDestroy()
    }

    private fun hasLocationPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, LifeDataApp.CHANNEL_TRACKING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notification_recording))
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
        const val ACTION_STOP = "app.lifedata.STOP"

        fun start(context: Context, action: String? = null) {
            ContextCompat.startForegroundService(context, Intent(context, TrackingService::class.java).setAction(action))
        }
    }
}
