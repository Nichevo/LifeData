package app.lifedata.tracking

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.lifedata.LifeDataApp
import app.lifedata.R
import app.lifedata.core.CategoryNode
import app.lifedata.core.CategoryTree
import app.lifedata.core.HomeWork
import app.lifedata.connect.EarlySync
import app.lifedata.core.HomeWorkDay
import app.lifedata.data.TimeSpent
import app.lifedata.data.notFromHome
import app.lifedata.data.workedFromHome
import app.lifedata.ui.Fmt
import app.lifedata.ui.MainActivity
import app.lifedata.widget.WidgetUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Asks whether you're working from home, in the morning or when you come home from work part way through the day. */
object HomeWorkAsk {
    private const val ID = 45
    private const val LOOK_BACK_MS = 3 * 86_400_000L
    private val turn = Mutex()

    /** Asks if there's something to ask just now. Safe to call as often as you like: each question is asked once. */
    suspend fun check(context: Context) = turn.withLock {
        val prefs = HomeWorkPrefs(context)
        // Only when you're known to be staying put, not on your way out of the door.
        // With your hours coming from EARLY there's no need to ask.
        if (!prefs.ask || EarlySync.connected(context) || !TrackingPrefs(context).stillHere) return@withLock
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED || !NotificationManagerCompat.from(context).areNotificationsEnabled()) return@withLock
        val db = (context.applicationContext as LifeDataApp).db
        val now = System.currentTimeMillis()
        val visits = db.visits().betweenNow(now - LOOK_BACK_MS, now + 1); val places = db.places().allNow()
        val days = TimeSpent.days(visits, places)
        val tree = CategoryTree(db.categories().allNow().map { CategoryNode(it.id, it.name, it.parentId, it.colorArgb) })
        val entries = TimeSpent.entries(visits, db.trips().betweenNow(now - LOOK_BACK_MS, now + 1), places)
        val said = db.homeWork().allNow().lastOrNull { it.date == days.date(now) }?.let { HomeWork.Said(it.worked, it.atMs) }
        val q = HomeWork.question(entries, prefs.hours, said, now, days, tree) ?: return@withLock
        val key = "${q.day.date} ${if (q.again) "again" else "first"}"
        if (prefs.asked == key) return@withLock
        prefs.asked = key

        val span = HomeWork.span(q.day.date, q.day.startMin, q.day.endMin, days)
        val body = "Yes counts ${Fmt.clocks(span.startMs, span.endMs, null, days.zoneAt(now))} as Work while you’re at home. You can change the hours on Today."
        try {
            NotificationManagerCompat.from(context).notify(ID, NotificationCompat.Builder(context, LifeDataApp.CHANNEL_HOME_WORK)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(if (q.again) "Working from home for the rest of today?" else "Working from home today?")
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(PendingIntent.getActivity(context, ID, MainActivity.intent(context, "today"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .addAction(0, "Yes", answer(context, q.day, true))
                .addAction(0, "Not today", answer(context, q.day, false))
                // After work it's no use asking. Today and the list of past days still have the question.
                .setTimeoutAfter(span.endMs - now)
                .setAutoCancel(true)
                .build())
        } catch (e: SecurityException) { Log.w("LifeData", "Notifications were just turned off", e) }
    }

    private fun answer(context: Context, day: HomeWorkDay, yes: Boolean) = PendingIntent.getBroadcast(context, if (yes) 46 else 47,
        Intent(context, HomeWorkReceiver::class.java).setAction(if (yes) "yes" else "no")
            .putExtra("day", day.date.toEpochDay()).putExtra("start", day.startMin).putExtra("end", day.endMin),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** You've answered, here or in the app. */
    fun clear(context: Context) = NotificationManagerCompat.from(context).cancel(ID)

    /** Looks in soon after you usually start. Each look sets up the next. */
    fun schedule(context: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
        val zone = ZoneId.systemDefault(); val now = LocalDateTime.now(zone)
        val hours = HomeWorkPrefs(context).hours
        fun at(d: LocalDate) = d.atTime(HomeWork.time(hours.startMin)).plusMinutes(HomeWork.SETTLE_MS / 60_000 + 1)
        val next = generateSequence(now.toLocalDate()) { it.plusDays(1) }.take(8).map(::at).firstOrNull { it > now && it.dayOfWeek in hours.days } ?: return
        val wait = next.atZone(zone).toInstant().toEpochMilli() - System.currentTimeMillis()
        WorkManager.getInstance(context).enqueueUniqueWork("home-work", policy, OneTimeWorkRequestBuilder<HomeWorkWorker>().setInitialDelay(wait.coerceAtLeast(0), TimeUnit.MILLISECONDS).build())
    }
}

class HomeWorkWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        try { HomeWorkAsk.check(applicationContext) } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("LifeData", "Couldn't ask about working from home", e) }
        HomeWorkAsk.schedule(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }
}

/** The buttons on the question. */
class HomeWorkReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val date = LocalDate.ofEpochDay(intent.getLongExtra("day", 0).takeIf { it > 0 } ?: return)
        val app = context.applicationContext as LifeDataApp
        HomeWorkAsk.clear(context)
        val pending = goAsync()
        app.appScope.launch {
            try {
                if (intent.action == "yes") app.repo.workedFromHome(listOf(HomeWorkDay(date, intent.getIntExtra("start", 0), intent.getIntExtra("end", 0)))) else app.repo.notFromHome(date)
                WidgetUpdater.updateAll(app)
            } finally { pending.finish() }
        }
    }
}
