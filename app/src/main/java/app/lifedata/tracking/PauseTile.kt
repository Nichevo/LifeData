package app.lifedata.tracking

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.lifedata.ui.Fmt
import app.lifedata.ui.MainActivity
import app.lifedata.ui.PauseActivity
import java.time.ZoneId

/** The Quick Settings button: tap to pause recording for a while, and again to carry on. */
class PauseTile : TileService() {
    override fun onStartListening() {
        val prefs = TrackingPrefs(this)
        qsTile?.apply {
            state = if (prefs.enabled && !prefs.paused) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = "LifeData"
            subtitle = if (!prefs.enabled) "Not recording" else if (prefs.paused) "Paused until " + Fmt.until(prefs.pausedUntilMs, ZoneId.systemDefault()) else "Recording. Tap to pause"
            updateTile()
        }
    }

    // Not from the lock screen: someone else could stop your record there.
    override fun onClick() = if (isLocked) unlockAndRun(::tapped) else tapped()

    private fun tapped() {
        val prefs = TrackingPrefs(this)
        if (prefs.enabled && prefs.paused) { Pausing.resume(this); return }
        open(if (prefs.enabled) Intent(this, PauseActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else MainActivity.intent(this, "data"))
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun open(intent: Intent) {
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 6, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else @Suppress("DEPRECATION") startActivityAndCollapse(intent)
    }

    companion object {
        /** Has the button show what's going on now. */
        fun refresh(context: Context) = requestListeningState(context, ComponentName(context, PauseTile::class.java))
    }
}
