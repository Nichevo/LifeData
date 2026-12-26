package app.lifedata.connect

import android.content.Context
import android.util.Log
import androidx.health.connect.client.permission.HealthPermission
import app.lifedata.LifeDataApp
import app.lifedata.core.Sleep
import app.lifedata.core.Span
import app.lifedata.data.keepSleep
import kotlinx.coroutines.CancellationException

/** Keeps the times you were asleep, so Home can be shown without them. Health Connect only offers the last 30 days unless you allow more. */
object SleepSync {
    private const val DAY_MS = 86_400_000L
    private const val OLDEST_DAYS = 3650L
    private fun prefs(c: Context) = c.getSharedPreferences("sleep", Context.MODE_PRIVATE)

    fun apart(c: Context) = prefs(c).getBoolean("apart", true)
    fun setApart(c: Context, on: Boolean) = prefs(c).edit().putBoolean("apart", on).apply()
    /** After a restore or "Delete all my data", older nights are read again if they're ever wanted. */
    fun forget(c: Context) = prefs(c).edit().remove("history").apply()

    /** True if anything changed. Quietly does nothing when it's off, not allowed, or can't be read just now. */
    suspend fun run(context: Context): Boolean {
        if (!apart(context) || !HealthData.sleepGranted(context)) return false
        val now = System.currentTimeMillis()
        val history = HealthData.allows(context, HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY)
        val older = history && !prefs(context).getBoolean("history", false)
        val from = now - (if (older) OLDEST_DAYS else 29) * DAY_MS
        return try {
            val nights = Sleep.nights(HealthData.sleeps(context, from, now))
            // A night already under way at the edge would come back without its start, so it's left as it was.
            val changed = (context.applicationContext as LifeDataApp).repo.keepSleep(Span(from + DAY_MS, now + DAY_MS), nights)
            if (older) prefs(context).edit().putBoolean("history", true).apply()
            changed
        } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("LifeData", "Couldn't read sleep", e); false }
    }

    /** For work done while LifeData is closed. */
    suspend fun inBackground(context: Context): Boolean =
        HealthData.allows(context, HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND) && run(context)
}
