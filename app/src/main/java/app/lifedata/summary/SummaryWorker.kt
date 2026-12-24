package app.lifedata.summary

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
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
import app.lifedata.core.WeeklySummary
import app.lifedata.data.TimeSpent
import app.lifedata.data.toGoal
import app.lifedata.ui.Fmt
import app.lifedata.ui.MainActivity
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/**
 * Wakes every few hours; on Sunday from 6 pm it posts one summary of the week. If the phone was off
 * or asleep all evening, it comes on Monday or Tuesday instead.
 */
class SummaryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (!enabled(ctx)) return Result.success()
        val prefs = ctx.getSharedPreferences("summary", Context.MODE_PRIVATE)
        val week = WeeklySummary.due(LocalDateTime.now(), prefs.getString("sentWeek", null)) ?: return Result.success()
        // While notifications are off nothing can be shown, so it isn't marked as sent either.
        if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) return Result.success()
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return Result.success()

        val app = ctx as LifeDataApp
        val db = app.db
        val tree = CategoryTree(db.categories().allNow().map { CategoryNode(it.id, it.name, it.parentId, it.colorArgb) })
        val visits = db.visits().allNow(); val tripRows = db.trips().allNow(); val places = db.places().allNow()
        val entries = TimeSpent.entries(visits, tripRows, places)
        val trips = TimeSpent.trips(tripRows)
        val rollups = Rollups(tree, TimeSpent.days(visits, places))
        val r = rollups.rangeContaining(week, Period.WEEK)
        val range = r.startMs(rollups.days) to r.endMs(rollups.days)
        // Just installed, or not recording then: there's nothing to say about that week.
        if (entries.none { it.endMs > range.first && it.startMs < range.second }) return Result.success()
        val totals = rollups.totals(entries, week, Period.WEEK, upToMs = System.currentTimeMillis())
        val goals = db.goals().allNow().map { it.toGoal() }.map { g ->
            "" to Goals.progress(g, entries, trips, tree, range)
        }
        val km = Goals.progress(Goal(0, GoalKind.DISTANCE, 1.0), entries, trips, tree, range).value
        val (title, body) = WeeklySummary.text(totals, goals, km, Fmt::duration)

        val open = PendingIntent.getActivity(ctx, 2, MainActivity.intent(ctx, "trends"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        NotificationManagerCompat.from(ctx).notify(42, NotificationCompat.Builder(ctx, LifeDataApp.CHANNEL_SUMMARY)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build())
        prefs.edit().putString("sentWeek", week.toString()).apply()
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
