package app.lifedata.summary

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
import app.lifedata.core.CategoryNode
import app.lifedata.core.CategoryTree
import app.lifedata.core.Goal
import app.lifedata.core.GoalKind
import app.lifedata.core.Goals
import app.lifedata.core.Period
import app.lifedata.core.Rollups
import app.lifedata.core.TimeEntry
import app.lifedata.core.TripInfo
import app.lifedata.core.TravelMode
import app.lifedata.core.WeeklySummary
import app.lifedata.data.toGoal
import app.lifedata.ui.Fmt
import app.lifedata.ui.MainActivity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * Wakes every few hours; on Sunday from 6 pm it posts one summary of the week (once per week).
 */
class SummaryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (!enabled(ctx)) return Result.success()
        val zone = ZoneId.systemDefault()
        val now = ZonedDateTime.now(zone)
        val prefs = ctx.getSharedPreferences("summary", Context.MODE_PRIVATE)
        val weekKey = now.toLocalDate().with(DayOfWeek.MONDAY).toString()
        if (now.dayOfWeek != DayOfWeek.SUNDAY || now.hour < 18 || prefs.getString("sentWeek", null) == weekKey) return Result.success()

        val app = ctx as LifeDataApp
        val db = app.db
        val tree = CategoryTree(db.categories().allNow().map { CategoryNode(it.id, it.name, it.parentId, it.colorArgb) })
        val places = db.places().allNow().associate { it.id to it.categoryId }
        val entries = db.visits().allNow().map { TimeEntry(it.startMs, it.endMs, it.categoryOverrideId ?: places[it.placeId] ?: CategoryTree.OTHER_ID, it.placeId) } +
            db.trips().allNow().map { TimeEntry(it.startMs, it.endMs, CategoryTree.TRAVEL_ID, null) }
        val trips = db.trips().allNow().map { TripInfo(it.startMs, it.endMs, it.distanceM, runCatching { TravelMode.valueOf(it.mode) }.getOrDefault(TravelMode.UNKNOWN)) }
        val rollups = Rollups(tree, zone)
        val today = LocalDate.now(zone)
        val totals = rollups.totals(entries, today, Period.WEEK, upToMs = System.currentTimeMillis())
        val r = rollups.rangeContaining(today, Period.WEEK)
        val range = r.startMs(zone) to r.endMs(zone)
        val goals = db.goals().allNow().map { it.toGoal() }.map { g ->
            "" to Goals.progress(g, entries, trips, tree, range)
        }
        val km = Goals.progress(Goal(0, GoalKind.DISTANCE, 1.0), entries, trips, tree, range).value
        val (title, body) = WeeklySummary.text(totals, goals, km, Fmt::duration)

        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            val open = PendingIntent.getActivity(ctx, 2, Intent(ctx, MainActivity::class.java).putExtra("open", "trends"), PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(ctx, LifeDataApp.CHANNEL_SUMMARY)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(ctx).notify(42, n)
        }
        prefs.edit().putString("sentWeek", weekKey).apply()
        return Result.success()
    }

    companion object {
        private const val WORK = "weekly-summary"

        fun enabled(context: Context) = context.getSharedPreferences("summary", Context.MODE_PRIVATE).getBoolean("on", true)

        fun setEnabled(context: Context, on: Boolean) {
            context.getSharedPreferences("summary", Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
            if (on) schedule(context) else WorkManager.getInstance(context).cancelUniqueWork(WORK)
        }

        fun schedule(context: Context) {
            if (!enabled(context)) return
            val req = PeriodicWorkRequestBuilder<SummaryWorker>(3, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
