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
import android.util.Log
import app.lifedata.LifeDataApp
import app.lifedata.R
import app.lifedata.connect.EarlySync
import app.lifedata.connect.SleepSync
import app.lifedata.core.CategoryNode
import app.lifedata.core.CategoryTree
import app.lifedata.core.Goal
import app.lifedata.core.GoalKind
import app.lifedata.core.Goals
import app.lifedata.core.MonthRecap
import app.lifedata.core.Period
import app.lifedata.core.Rollups
import app.lifedata.core.TimeEntry
import app.lifedata.core.TripInfo
import app.lifedata.core.WeeklySummary
import app.lifedata.data.ShownTime
import app.lifedata.data.TimeSpent
import app.lifedata.data.worked
import app.lifedata.data.toGoal
import app.lifedata.ui.Fmt
import app.lifedata.ui.MainActivity
import app.lifedata.widget.WidgetUpdater
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Wakes every few hours. On Sunday from 6 pm it posts one summary of the week, and on the 1st from 9 am
 * a recap of the month. If the phone was off or asleep then, they come in the next few days instead.
 */
class SummaryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val ctx get() = applicationContext
    private val prefs get() = ctx.getSharedPreferences("summary", Context.MODE_PRIVATE)

    override suspend fun doWork(): Result {
        val slept = SleepSync.inBackground(ctx); val tracked = EarlySync.run(ctx)
        if (slept || tracked) WidgetUpdater.updateAll(ctx)
        val now = LocalDateTime.now()
        val week = if (enabled(ctx)) WeeklySummary.due(now, prefs.getString("sentWeek", null)) else null
        val month = if (recapEnabled(ctx)) MonthRecap.due(now, prefs.getString("sentMonth", null)) else null
        if (week == null && month == null) return Result.success()
        // While notifications are off nothing can be shown, so it isn't marked as sent either.
        if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) return Result.success()
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return Result.success()

        val db = (ctx as LifeDataApp).db
        val tree = CategoryTree(db.categories().allNow().map { CategoryNode(it.id, it.name, it.parentId, it.colorArgb) })
        val visits = db.visits().allNow(); val tripRows = db.trips().allNow(); val places = db.places().allNow()
        val entries = TimeSpent.entries(visits, tripRows, places)
        val trips = TimeSpent.trips(tripRows)
        val counted = ShownTime(entries, Rollups(tree, TimeSpent.days(visits, places)), tree, emptyList(), db.worked(), db.sleeps().allNow().map { it.toCore() })
        week?.let { weekly(it, entries, trips, counted) }
        month?.let { monthly(it, entries, trips, counted) }
        return Result.success()
    }

    private suspend fun weekly(week: LocalDate, entries: List<TimeEntry>, trips: List<TripInfo>, counted: ShownTime) {
        val rollups = counted.rollups; val tree = counted.tree
        val r = rollups.rangeContaining(week, Period.WEEK)
        val range = r.startMs(rollups.days) to r.endMs(rollups.days)
        // Just installed, or not recording then: there's nothing to say about that week.
        if (entries.none { it.endMs > range.first && it.startMs < range.second }) return
        val totals = rollups.totals(counted.entries, week, Period.WEEK, upToMs = System.currentTimeMillis())
        val goals = ctx.let { it as LifeDataApp }.db.goals().allNow().map { it.toGoal() }.map { g -> "" to Goals.progress(g, entries, trips, tree, range, counted.entries) }
        val km = Goals.progress(Goal(0, GoalKind.DISTANCE, 1.0), entries, trips, tree, range).value
        val (title, body) = WeeklySummary.text(totals, goals, km, Fmt::duration)
        post(42, title, body, "trends")
        prefs.edit().putString("sentWeek", week.toString()).apply()
    }

    private fun monthly(month: YearMonth, entries: List<TimeEntry>, trips: List<TripInfo>, counted: ShownTime) {
        val recap = MonthRecap.of(month, entries, trips, counted.rollups, System.currentTimeMillis(), counted.entries) ?: return
        val body = buildString {
            append("${recap.places} ${if (recap.places == 1) "place" else "places"}, ${recap.newPlaces.size} of them new. Travelled ${Fmt.distance(recap.travelledM)}.")
            recap.changes.firstOrNull()?.let { val ms = it.deltaMs ?: 0; append(" ${it.category.name} ${if (ms > 0) "up" else "down"} ${Fmt.duration(ms)} on the month before.") }
        }
        post(44, "Your ${month.format(DateTimeFormatter.ofPattern("MMMM"))} in LifeData", body, "insights/month/$month")
        prefs.edit().putString("sentMonth", month.toString()).apply()
    }

    private fun post(id: Int, title: String, body: String, screen: String) {
        val open = PendingIntent.getActivity(ctx, if (id == 42) 2 else id, MainActivity.intent(ctx, screen), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        try {
            NotificationManagerCompat.from(ctx).notify(id, NotificationCompat.Builder(ctx, LifeDataApp.CHANNEL_SUMMARY)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build())
        } catch (e: SecurityException) { Log.w("LifeData", "Notifications were just turned off", e) }
    }

    companion object {
        private const val WORK = "weekly-summary"
        private fun prefs(context: Context) = context.getSharedPreferences("summary", Context.MODE_PRIVATE)

        fun enabled(context: Context) = prefs(context).getBoolean("on", true)
        fun recapEnabled(context: Context) = prefs(context).getBoolean("recapOn", true)

        fun setEnabled(context: Context, on: Boolean) = prefs(context).edit().putBoolean("on", on).apply()
        fun setRecapEnabled(context: Context, on: Boolean) = prefs(context).edit().putBoolean("recapOn", on).apply()

        /** Always: it also keeps sleep up to date while LifeData is closed, where that's allowed. */
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<SummaryWorker>(3, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
