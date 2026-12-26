package app.lifedata.tracking

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.lifedata.LifeDataApp
import app.lifedata.data.ActivityEntity
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.DetectedActivity
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import kotlinx.coroutines.launch

/** Wakes the recorder on boot, when you leave a geofence, or when you start or stop moving. */
class TrackingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = TrackingPrefs(context)
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                if (prefs.enabled) TrackingService.start(context)

            ACTION_PAUSE_OVER -> if (prefs.enabled && prefs.pausedUntilMs > 0 && !prefs.paused) {
                if (!TrackingService.tell(intent)) TrackingService.start(context)
            }

            ACTION_GEOFENCE -> {
                val event = GeofencingEvent.fromIntent(intent) ?: return
                if (!event.hasError() && event.geofenceTransition == Geofence.GEOFENCE_TRANSITION_EXIT && prefs.enabled && !prefs.paused) {
                    TrackingService.start(context, TrackingService.ACTION_MOVING)
                }
            }

            ACTION_ACTIVITY -> {
                if (prefs.paused || !ActivityTransitionResult.hasResult(intent)) return
                val result = ActivityTransitionResult.extractResult(intent) ?: return
                val app = context.applicationContext as LifeDataApp
                val pending = goAsync()
                app.appScope.launch {
                    try {
                        result.transitionEvents.forEach { e ->
                            app.db.activities().insert(
                                ActivityEntity(
                                    timeMs = System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtimeNanos() - e.elapsedRealTimeNanos) / 1_000_000,
                                    type = name(e.activityType),
                                    entering = e.transitionType == ActivityTransition.ACTIVITY_TRANSITION_ENTER,
                                )
                            )
                        }
                    } finally {
                        pending.finish()
                    }
                }
                val last = result.transitionEvents.lastOrNull() ?: return
                if (!prefs.enabled) return
                val entering = last.transitionType == ActivityTransition.ACTIVITY_TRANSITION_ENTER
                if (last.activityType == DetectedActivity.STILL && entering && prefs.mode == TrackingService.MODE_MOVING) {
                    TrackingService.start(context, TrackingService.ACTION_STILL)
                } else if (last.activityType != DetectedActivity.STILL && entering && prefs.mode == TrackingService.MODE_STILL) {
                    TrackingService.start(context, TrackingService.ACTION_MOVING)
                }
            }
        }
    }

    private fun name(type: Int) = when (type) {
        DetectedActivity.STILL -> "STILL"
        DetectedActivity.WALKING -> "WALKING"
        DetectedActivity.RUNNING -> "RUNNING"
        DetectedActivity.ON_BICYCLE -> "ON_BICYCLE"
        DetectedActivity.IN_VEHICLE -> "IN_VEHICLE"
        DetectedActivity.ON_FOOT -> "ON_FOOT"
        else -> "UNKNOWN"
    }

    companion object {
        const val ACTION_GEOFENCE = "app.lifedata.GEOFENCE"
        const val ACTION_PAUSE_OVER = "app.lifedata.PAUSE_OVER"
        const val ACTION_ACTIVITY = "app.lifedata.ACTIVITY"
    }
}
