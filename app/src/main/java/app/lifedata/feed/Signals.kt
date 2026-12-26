package app.lifedata.feed

import android.content.Context
import android.content.Intent
import app.lifedata.LifeDataApp
import app.lifedata.core.Area
import app.lifedata.core.CategoryNode
import app.lifedata.core.CategoryTree
import app.lifedata.core.KnownPlace
import app.lifedata.core.Presence
import app.lifedata.data.AppDatabase
import app.lifedata.data.PlaceEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Tells the apps you've chosen when you arrive at or leave a place you've chosen. It's a broadcast
 * addressed to each app by name, so nothing else on the phone hears it and nothing leaves the phone.
 */
object Signals {
    const val ARRIVED = "app.lifedata.ARRIVED"
    const val LEFT = "app.lifedata.LEFT"
    private val turn = Mutex()

    /** You've settled somewhere, and the visit there has just been worked out. */
    suspend fun settled(context: Context) {
        if (!FeedPrefs(context).signals) return
        turn.withLock { moveTo(context, currentPlace(context.db())) }
    }

    /** On the move: says so once you're clearly away from where you were. */
    suspend fun moving(context: Context, lat: Double, lon: Double, accuracyM: Float) {
        val prefs = FeedPrefs(context)
        if (!prefs.signals || prefs.atPlace == 0L) return
        turn.withLock {
            val p = context.db().places().byIdNow(prefs.atPlace)
            if (p == null || Presence.hasLeft(KnownPlace(p.id, p.name, p.lat, p.lon, p.radiusM, p.categoryId, Area.decode(p.area)), lat, lon, accuracyM.toDouble())) moveTo(context, null)
        }
    }

    /** Starts from where you are now, without saying you've just arrived there. */
    suspend fun begin(context: Context) = turn.withLock { FeedPrefs(context).atPlace = currentPlace(context.db()) ?: 0 }

    /** What a real one looks like, to every app you've chosen. */
    suspend fun test(context: Context) {
        val db = context.db(); val prefs = FeedPrefs(context)
        val place = (currentPlace(db) ?: prefs.places.firstOrNull())?.let { db.places().byIdNow(it) }?.takeUnless { it.isPrivate }
        send(context, place, arrived = true, test = true)
    }

    private fun Context.db() = (applicationContext as LifeDataApp).db

    private suspend fun currentPlace(db: AppDatabase): Long? {
        val now = System.currentTimeMillis()
        val last = db.visits().betweenNow(now - 86_400_000L, now + 1).maxByOrNull { it.endMs } ?: return null
        return last.placeId.takeIf { db.trips().betweenNow(last.endMs, now + 1).none { it.endMs > last.endMs } }
    }

    private suspend fun moveTo(context: Context, to: Long?) {
        val prefs = FeedPrefs(context)
        val changes = Presence.changes(prefs.atPlace.takeIf { it > 0 }, to)
        prefs.atPlace = to ?: 0
        for (c in changes) if (c.placeId in prefs.places) {
            // Made private since you chose it.
            val p = context.db().places().byIdNow(c.placeId)?.takeUnless { it.isPrivate } ?: continue
            send(context, p, c.arrived, test = false)
        }
    }

    private suspend fun send(context: Context, place: PlaceEntity?, arrived: Boolean, test: Boolean) {
        val prefs = FeedPrefs(context); val now = System.currentTimeMillis()
        val tree = CategoryTree(context.db().categories().allNow().map { CategoryNode(it.id, it.name, it.parentId, it.colorArgb) })
        val name = place?.name ?: "Test place"
        for (app in prefs.apps) context.sendBroadcast(
            Intent(if (arrived) ARRIVED else LEFT).setPackage(app).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra("place", name)
                .putExtra("group", tree.path(place?.categoryId ?: CategoryTree.OTHER_ID).joinToString(" > ") { it.name })
                .putExtra("time", DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochMilli(now / 1000 * 1000).atZone(ZoneId.systemDefault())))
                .putExtra("test", test),
        )
        prefs.lastSent = ((if (arrived) "arrived at " else "left ") + name + if (test) " (a test)" else "") to now
    }
}
