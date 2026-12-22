package app.lifedata.tracking

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.lifedata.LifeDataApp
import app.lifedata.R
import app.lifedata.ui.Fmt
import app.lifedata.ui.MainActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Looks in every couple of hours. If Android has stopped the recorder it's started again, and if
 * that isn't allowed, or no location has arrived for hours, you're told, once for each time it stops.
 */
class RecorderCheck(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val prefs = TrackingPrefs(ctx)
        if (!prefs.enabled) return Result.success()
        if (!TrackingService.running && TrackingService.start(ctx)) delay(5_000)
        val last = (ctx as LifeDataApp).db.points().latest().first()?.timeMs ?: return Result.success()
        val quiet = System.currentTimeMillis() - last
        val stopped = !TrackingService.running && quiet > STOPPED_MS
        if (!stopped && quiet < SILENT_MS) { clear(ctx); return Result.success() }
        if (prefs.alertedForMs == last) return Result.success()
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return Result.success()

        val zone = ZoneId.systemDefault()
        val at = Instant.ofEpochMilli(last).atZone(zone)
        val since = Fmt.clock(last, zone) + if (at.toLocalDate() == LocalDate.now(zone)) "" else at.format(DateTimeFormatter.ofPattern(" 'on' EEEE d MMMM"))
        val body = if (stopped) "Nothing has been recorded since $since. Tap to start it again."
            else "No location has arrived since $since. Check that Location is on and LifeData is allowed to use it all the time."
        val open = PendingIntent.getActivity(ctx, 3, Intent(ctx, MainActivity::class.java).putExtra("open", "timeline"), PendingIntent.FLAG_IMMUTABLE)
        NotificationManagerCompat.from(ctx).notify(ID, NotificationCompat.Builder(ctx, LifeDataApp.CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Recording has stopped")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build())
        prefs.alertedForMs = last
        return Result.success()
    }

    companion object {
        private const val WORK = "recorder-check"
        private const val ID = 43
        private const val STOPPED_MS = 2 * 3_600_000L
        /** Overnight a phone left alone can go hours without a fix, so this is longer than a night's sleep. */
        private const val SILENT_MS = 12 * 3_600_000L

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<RecorderCheck>(2, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun clear(context: Context) = NotificationManagerCompat.from(context).cancel(ID)
    }
}
