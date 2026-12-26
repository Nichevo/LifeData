package app.lifedata

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import app.lifedata.data.AppDatabase
import app.lifedata.data.Repository
import app.lifedata.data.trimChanges
import app.lifedata.processing.DayProcessor
import app.lifedata.processing.PlaceNamer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class LifeDataApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val db by lazy { AppDatabase.create(this) }
    val repo by lazy { Repository(db) }
    val processor by lazy { DayProcessor(db) }
    val namer by lazy { PlaceNamer(this, repo) }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_TRACKING, getString(R.string.channel_tracking), NotificationManager.IMPORTANCE_MIN)
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_SUMMARY, "Weekly summary and monthly recap", NotificationManager.IMPORTANCE_DEFAULT)
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Recording has stopped", NotificationManager.IMPORTANCE_DEFAULT)
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_HOME_WORK, "Working from home", NotificationManager.IMPORTANCE_DEFAULT)
        )
        app.lifedata.ui.Looks.load(this)
        app.lifedata.tracking.Pausing.load(this)
        app.lifedata.summary.SummaryWorker.schedule(this)
        app.lifedata.tracking.RecorderCheck.schedule(this)
        app.lifedata.tracking.HomeWorkAsk.schedule(this)
        if (app.lifedata.sync.DropboxSync(this).isConnected) app.lifedata.sync.MileageLogWorker.schedule(this)
        appScope.launch {
            repo.seedIfEmpty()
            repo.fixHomeWorkCategories()
            app.lifedata.data.Upgrades.run(this@LifeDataApp, repo)
            repo.trimPoints(app.lifedata.ui.screens.DataPrefs.keepPointsDays(this@LifeDataApp))
            repo.trimChanges()
            db.gpsOn().deleteOlderThan(System.currentTimeMillis() - 90 * 86_400_000L)
            // Re-detect the last day on each start so improvements to detection apply to recent data.
            val now = System.currentTimeMillis()
            processor.processWindow(now - 24 * 3_600_000L, now)
            namer.nameAll()
            app.lifedata.widget.WidgetUpdater.updateAll(this@LifeDataApp)
            runCatching { app.lifedata.widget.WidgetUpdater.publishPreviews(this@LifeDataApp) }
        }
        org.maplibre.android.MapLibre.getInstance(this)
    }

    /** The phone went dark or light. Widgets are drawn ahead of time, so they need drawing again. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (app.lifedata.ui.Looks.load(this, newConfig)) appScope.launch { app.lifedata.widget.WidgetUpdater.updateAll(this@LifeDataApp) }
    }

    companion object {
        const val CHANNEL_TRACKING = "tracking"
        const val CHANNEL_SUMMARY = "summary"
        const val CHANNEL_ALERTS = "alerts"
        const val CHANNEL_HOME_WORK = "homeWork"
    }
}
