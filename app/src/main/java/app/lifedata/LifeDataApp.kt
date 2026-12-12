package app.lifedata

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import app.lifedata.data.AppDatabase
import app.lifedata.data.Repository
import app.lifedata.processing.DayProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class LifeDataApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val db by lazy { AppDatabase.create(this) }
    val repo by lazy { Repository(db) }
    val processor by lazy { DayProcessor(db) }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_TRACKING, getString(R.string.channel_tracking), NotificationManager.IMPORTANCE_MIN)
        )
        appScope.launch { repo.seedIfEmpty() }
    }

    companion object {
        const val CHANNEL_TRACKING = "tracking"
    }
}
