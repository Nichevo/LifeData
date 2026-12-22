package app.lifedata.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.lifedata.LifeDataApp
import app.lifedata.core.MileageLog
import app.lifedata.core.TravelMode
import app.lifedata.data.PointEntity
import app.lifedata.data.TripEntity
import app.lifedata.data.dataLock
import com.dropbox.core.v2.DbxClientV2
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.withLock

/**
 * Brings in car trips that the mileage app writes to Dropbox. Read-only: nothing in that
 * folder is ever written, moved or deleted. Follows the format's own rules: manifest first,
 * fetch only trips whose revision changed, and remove trips the manifest no longer lists.
 */
class MileageLogImport(private val context: Context) {
    private val prefs = SyncPrefs(context)
    private val app get() = context.applicationContext as LifeDataApp

    /** Only one import at a time: opening the app, the hourly check and a sync can all start one. */
    suspend fun run(): String = lock.withLock { runLocked() }

    private suspend fun runLocked(): String {
        removeDuplicates()
        val dropbox = DropboxSync(context)
        if (!dropbox.isConfigured || !dropbox.isConnected) return "Connect Dropbox first."
        val c = dropbox.client()
        val folder = findFolder(c) ?: return done(
            "No mileage trips found yet. Looked in " + candidates().joinToString(" and ") + ".")
        val manifest = try {
            MileageLog.parseManifest(read(c, "$folder/manifest.json"))
        } catch (e: MileageLog.NewerVersionException) {
            return done("The mileage app is using a newer file format (v${e.version}). Update LifeData to read it.")
        }

        val db = app.db
        val existing = db.trips().fromSource(SOURCE).filter { it.externalId != null }.associateBy { it.externalId!! }
        val plan = MileageLog.plan(manifest, existing.mapValues { it.value.revision.orEmpty() }, skip = db.removed().externalIds().toSet())

        var added = 0; var updated = 0; var skipped = 0
        for (entry in plan.fetch) {
            val text = runCatching { read(c, "$folder/${entry.path.trimStart('/')}") }.getOrNull() ?: continue
            val trip = try { MileageLog.parseTrip(text) } catch (e: MileageLog.NewerVersionException) { skipped++; continue } catch (e: Exception) { continue }
            val old = existing[trip.id]
            upsert(trip, MileageLog.withoutTrack(text), old)
            if (old == null) added++ else updated++
        }
        for (r in plan.remove) {
            val old = existing[r.id] ?: continue
            dataLock.withLock {
                db.trips().delete(old.id)
                db.points().deleteSourceBetween(SOURCE, old.startMs, old.endMs)
            }
        }
        val parts = listOfNotNull(
            "$added new".takeIf { added > 0 }, "$updated updated".takeIf { updated > 0 },
            "${plan.remove.size} removed".takeIf { plan.remove.isNotEmpty() },
            "$skipped in a newer format, skipped".takeIf { skipped > 0 },
        )
        val total = manifest.trips.size
        return done(if (parts.isEmpty()) "Up to date: $total car trips from $folder." else parts.joinToString(", ") + ". $total car trips from $folder.")
    }

    /**
     * Earlier builds could import the same trip more than once when two checks ran together.
     * Keep one copy of each, and re-read it so its route is stored exactly once.
     */
    private suspend fun removeDuplicates() = dataLock.withLock {
        val db = app.db
        db.trips().fromSource(SOURCE).filter { it.externalId != null }.groupBy { it.externalId!! }.values.filter { it.size > 1 }.forEach { copies ->
            val keep = copies.minByOrNull { it.id }!!
            copies.filter { it.id != keep.id }.forEach { db.trips().delete(it.id) }
            db.points().deleteSourceBetween(SOURCE, copies.minOf { it.startMs }, copies.maxOf { it.endMs })
            db.trips().update(keep.copy(revision = ""))
        }
    }

    private suspend fun upsert(t: MileageLog.Trip, details: String, old: TripEntity?) = dataLock.withLock {
        val db = app.db
        // Deleted while its file was being read.
        if (t.id in db.removed().externalIds()) return@withLock
        val distanceM = (t.distanceKm ?: 0.0) * 1000
        val title = t.title?.takeIf { !it.startsWith("Trip ") } ?: listOfNotNull(t.startPlace, t.endPlace).takeIf { it.isNotEmpty() }?.joinToString(" → ")
        val row = TripEntity(
            id = old?.id ?: 0, startMs = t.startMs, endMs = t.endMs, distanceM = distanceM, mode = TravelMode.DRIVING.name,
            source = SOURCE, externalId = t.id, revision = t.revision, title = title, extJson = details,
        )
        if (old != null) {
            db.points().deleteSourceBetween(SOURCE, old.startMs, old.endMs)
            db.trips().update(row)
        } else db.trips().insertAll(listOf(row))
        // The car trip replaces what the phone guessed for that time: drop overlapping automatic
        // trips and any brief "visits" (traffic lights, queues) inside it.
        db.trips().betweenNow(t.startMs, t.endMs).filter { it.source == "auto" }.forEach { db.trips().delete(it.id) }
        db.visits().betweenNow(t.startMs, t.endMs)
            .filter { !it.isKept && it.startMs >= t.startMs - 60_000 && it.endMs <= t.endMs + 60_000 }
            .forEach { db.visits().delete(it.id) }
        if (t.track.isNotEmpty()) db.points().insertAll(t.track.map {
            PointEntity(timeMs = it.timeMs, lat = it.lat, lon = it.lon, accuracyM = it.accuracyM ?: 10f, speedMps = it.speedMps, source = SOURCE, altitudeM = it.altM)
        })
    }

    private fun candidates() = listOfNotNull(prefs.mileageFolder?.trim()?.trimEnd('/')?.takeIf { it.isNotBlank() }?.let { if (it.startsWith("/")) it else "/$it" })
        .ifEmpty { listOf("/mileage", "/MileageLog", "/LifeData/MileageLog") }

    private fun findFolder(c: DbxClientV2): String? = candidates().firstOrNull { f ->
        runCatching { c.files().getMetadata("$f/manifest.json") }.isSuccess
    }

    private fun read(c: DbxClientV2, path: String): String {
        val out = ByteArrayOutputStream()
        c.files().download(path).download(out)
        return out.toString(Charsets.UTF_8.name())
    }

    private fun done(msg: String): String {
        prefs.mileageResult = msg
        prefs.mileageLastMs = System.currentTimeMillis()
        return msg
    }

    companion object {
        const val SOURCE = TripEntity.MILEAGE
        private val lock = kotlinx.coroutines.sync.Mutex()
    }
}

/** Checks for new car trips about every hour whenever there's a connection. */
class MileageLogWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        MileageLogImport(applicationContext).run()
        Result.success()
    } catch (e: Exception) {
        SyncPrefs(applicationContext).mileageResult = "Couldn't check for car trips: ${e.message}"
        Result.retry()
    }

    companion object {
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<MileageLogWorker>(1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("mileagelog-import", ExistingPeriodicWorkPolicy.KEEP, req)
        }
        fun cancel(context: Context) = WorkManager.getInstance(context).cancelUniqueWork("mileagelog-import")
    }
}
