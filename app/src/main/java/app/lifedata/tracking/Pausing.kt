package app.lifedata.tracking

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import app.lifedata.LifeDataApp
import app.lifedata.data.AppDatabase
import app.lifedata.data.OutageEntity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Recording paused by you, until a time you picked. The recorder stays alive with everything switched
 * off, because Android may not let it start again from the background once it's gone.
 */
object Pausing {
    private val state = MutableStateFlow(0L)
    /** When the pause ends, or 0. Can be just past if the phone was slow to wake up. */
    val untilMs: StateFlow<Long> get() = state

    /** At start-up, and whenever it changes. */
    fun load(context: Context) { state.value = TrackingPrefs(context).pausedUntilMs }

    /** Main thread only, as is [resume]. */
    fun pause(context: Context, untilMs: Long) = send(context, Intent(context, TrackingService::class.java).setAction(TrackingService.ACTION_PAUSE).putExtra(TrackingService.UNTIL, untilMs))
    fun resume(context: Context) = send(context, Intent(context, TrackingService::class.java).setAction(TrackingService.ACTION_RESUME))

    private fun send(context: Context, intent: Intent) {
        if (TrackingService.tell(intent)) return
        try { ContextCompat.startForegroundService(context, intent) } catch (e: RuntimeException) { Log.w("LifeData", "Couldn't change the pause", e) }
    }

    /** Recording was switched off altogether, so the pause is over too. */
    internal fun forget(context: Context) {
        val prefs = TrackingPrefs(context)
        if (prefs.pausedUntilMs == 0L) return
        val now = System.currentTimeMillis()
        prefs.pausedUntilMs = 0
        prefs.lastSeenMs = minOf(prefs.lastSeenMs, now)
        load(context)
        val app = context.applicationContext as LifeDataApp
        inTurn(app) { app.db.endPause(now) }
    }

    private var last: Job? = null

    /** Pausing and resuming straight away have to be saved in that order. */
    @Synchronized internal fun inTurn(app: LifeDataApp, block: suspend () -> Unit): Job {
        val before = last
        return app.appScope.launch { before?.join(); block() }.also { last = it }
    }
}

/** Saves a pause from [now] to [untilMs], or changes when the one you're in ends. */
internal suspend fun AppDatabase.beginPause(now: Long, untilMs: Long) {
    val going = outages().pauseAt(now)
    if (going != null) outages().update(going.copy(endMs = untilMs))
    else outages().insert(OutageEntity(startMs = now, endMs = untilMs, paused = true))
}

internal suspend fun AppDatabase.endPause(now: Long) {
    outages().pauseAt(now)?.let { outages().update(it.copy(endMs = maxOf(it.startMs, now))) }
}
