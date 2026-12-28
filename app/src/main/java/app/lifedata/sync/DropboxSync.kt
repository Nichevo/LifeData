package app.lifedata.sync

import android.content.Context
import app.lifedata.BuildConfig
import app.lifedata.LifeDataApp
import app.lifedata.core.BackupPlan
import app.lifedata.core.Exporters
import app.lifedata.core.LocalDays
import app.lifedata.data.AppDatabase
import app.lifedata.data.TimeSpent
import app.lifedata.data.Upgrades
import app.lifedata.data.copyTo
import app.lifedata.data.dayFeed
import app.lifedata.data.recordedDays
import app.lifedata.feed.FeedPrefs
import com.dropbox.core.DbxRequestConfig
import com.dropbox.core.android.Auth
import com.dropbox.core.oauth.DbxCredential
import com.dropbox.core.v2.DbxClientV2
import com.dropbox.core.v2.files.CommitInfo
import com.dropbox.core.v2.files.FileMetadata
import com.dropbox.core.v2.files.GetMetadataErrorException
import com.dropbox.core.v2.files.ListFolderErrorException
import com.dropbox.core.v2.files.UploadSessionCursor
import com.dropbox.core.v2.files.WriteMode
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.security.GeneralSecurityException
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Copies your data into the LifeData app folder in Dropbox:
 *   exports/lifedata.csv, exports/lifedata.geojson  - everything, rewritten each sync
 *   gpx/YYYY-MM-DD.gpx                              - one route file per day (last 7 days)
 *   feed/YYYY-MM-DD.json                            - a file about each finished day, if you've turned that on (older days when you ask)
 *   backup/lifedata-backup.ldbak                    - encrypted full database (if a passphrase is set)
 *   backup/daily/, backup/monthly/                  - the first backup of each day and month, kept for a week and half a year
 *   backup/older/                                   - backups from another phone or an earlier install, kept as they were
 * The phone stays the master copy; Dropbox gets copies.
 */
class DropboxSync(private val context: Context) {
    private val prefs = SyncPrefs(context)
    private val config = DbxRequestConfig.newBuilder("LifeData-Android/0.1").build()

    val isConfigured get() = BuildConfig.DROPBOX_APP_KEY.isNotBlank()
    val isConnected get() = prefs.dropboxCredential != null

    /** Opens the Dropbox app or browser to sign in. Call [finishSignIn] from onResume. */
    fun startSignIn() {
        prefs.awaitingSignIn = true
        Auth.startOAuth2PKCE(context, BuildConfig.DROPBOX_APP_KEY, config, listOf("files.content.write", "files.content.read"))
    }

    /**
     * Returns true if a sign-in just completed. Dropbox's library keeps handing back its last
     * answer for as long as the app runs, so without the check Disconnect would undo itself.
     */
    fun finishSignIn(): Boolean {
        if (!prefs.awaitingSignIn) return false
        val cred = Auth.getDbxCredential() ?: return false
        prefs.awaitingSignIn = false
        prefs.backupLinked = false // it may be another account
        prefs.dropboxCredential = DbxCredential.Writer.writeToString(cred)
        SyncWorker.schedule(context)
        MileageLogWorker.schedule(context)
        return true
    }

    fun disconnect() {
        prefs.awaitingSignIn = false
        prefs.dropboxCredential = null
        SyncWorker.cancel(context)
        MileageLogWorker.cancel(context)
        OlderDaysWorker.stop(context)
    }

    internal fun client(): DbxClientV2 {
        val cred = DbxCredential.Reader.readFully(prefs.dropboxCredential ?: error("Dropbox isn't connected"))
        return DbxClientV2(config, cred)
    }

    suspend fun syncNow(): String = syncing.withLock {
        val app = context.applicationContext as LifeDataApp
        val c = client()
        val days = TimeSpent.days(app.db.visits().allNow(), app.db.places().allNow())
        val rows = app.repo.exportRows()
        if (rows.isNotEmpty()) {
            upload(c, "/exports/lifedata.csv", Exporters.csv(rows).toByteArray())
            upload(c, "/exports/lifedata.geojson", Exporters.geoJson(rows).toByteArray())
        }
        var gpxDays = 0
        val today = LocalDate.now()
        for (i in 0..6) {
            val d = today.minusDays(i.toLong())
            val pts = app.repo.exportPoints(days.startOf(d), days.startOf(d.plusDays(1)))
            if (pts.isNotEmpty()) {
                upload(c, "/gpx/$d.gpx", Exporters.gpx(pts, "LifeData $d").toByteArray()); gpxDays++
            }
        }
        if (FeedPrefs(context).daily) feed(c, app, days, today)
        // An empty phone has nothing worth keeping, and must never replace a backup that has.
        val backedUp = prefs.backupPassphrase?.takeIf { rows.isNotEmpty() }?.let { pass ->
            // Put together in files, not in memory: after a few years it wouldn't fit.
            withScratch { plain, sealed ->
                plain.outputStream().use { app.db.copyTo(context, it) }
                BackupCrypto.encrypt(plain, sealed, pass.toCharArray())
                plain.delete()
                if (!prefs.backupLinked) setAside(c)
                upload(c, BACKUP_PATH, sealed)
                prefs.lastBackupBytes = sealed.length()
            }
            prefs.lastBackupMs = System.currentTimeMillis()
            prefs.backupLinked = true
            runCatching { keepDated(c, today) }
            true
        } ?: false
        runCatching { MileageLogImport(context).run() }
        val msg = "Synced ${rows.size} visits and trips, $gpxDays GPX days" + if (backedUp) ", encrypted backup" else ""
        prefs.lastSyncMs = System.currentTimeMillis()
        prefs.lastSyncResult = msg
        prefs.syncProblem = null
        prefs.synced(today)
        msg
    }

    /** The last week's finished days, again if you've corrected something since. Today's comes tomorrow. */
    private suspend fun feed(c: DbxClientV2, app: LifeDataApp, days: LocalDays, today: LocalDate) {
        val feed = FeedPrefs(context); val sent = feed.uploaded
        feed.uploaded = (1L..7L).map { today.minusDays(it) }.mapNotNull { d ->
            val text = app.repo.dayFeed(d, days, feed.parts) ?: return@mapNotNull null
            if (sent["$d"] != text.hashCode()) upload(c, "/feed/$d.json", text.toByteArray())
            "$d" to text.hashCode()
        }.toMap()
    }

    /**
     * Sends the file about every finished day there is, from where the last try got to. Ends early if [run] is
     * no longer the send you asked for. Other syncs get their turn between days, as years of them take a while.
     */
    suspend fun sendOlderDays(run: Long) {
        val app = context.applicationContext as LifeDataApp
        val feed = FeedPrefs(context); val c = client()
        val days = TimeSpent.days(app.db.visits().allNow(), app.db.places().allNow())
        val begun = feed.older
        if (begun.run != run) return
        val left = app.repo.recordedDays(days, begun.before ?: return)
        if (feed.older.run != run) return // stopped while that was being worked out
        feed.older = begun.copy(total = begun.sent + left.size)
        for (d in left) syncing.withLock {
            val text = app.repo.dayFeed(d, days, feed.parts)
            if (feed.older.run != run) return
            if (text != null) upload(c, "/feed/$d.json", text.toByteArray())
            val now = feed.older
            if (now.run != run) return
            feed.older = now.copy(before = d, sent = now.sent + 1)
        }
        if (feed.older.run == run) feed.older = feed.older.copy(run = 0, before = null, doneMs = System.currentTimeMillis())
    }

    /** Moves a backup this phone didn't make out of the way, instead of writing over it. */
    private fun setAside(c: DbxClientV2) {
        val old = backupIn(c) ?: return
        val made = OLDER_NAME.format(old.serverModified.toInstant().atZone(ZoneId.systemDefault()))
        c.files().moveV2Builder(BACKUP_PATH, "$OLDER_FOLDER/lifedata-backup-$made.ldbak").withAutorename(true).start()
    }

    /**
     * Keeps a dated copy, made inside Dropbox so nothing is uploaded twice. With these, a mistake
     * that has already been synced can still be undone by restoring an earlier day.
     */
    private fun keepDated(c: DbxClientV2, today: LocalDate) {
        for ((folder, name) in listOf(DAILY_FOLDER to BackupPlan.dayName(today), MONTHLY_FOLDER to BackupPlan.monthName(today))) {
            val have = filesIn(c, folder).map { it.name }
            if (name !in have) c.files().copyV2(BACKUP_PATH, "$folder/$name")
            BackupPlan.expired((have + name).distinct()).forEach { c.files().deleteV2("$folder/$it") }
        }
    }

    private fun filesIn(c: DbxClientV2, folder: String): List<FileMetadata> = try {
        var page = c.files().listFolder(folder)
        val found = page.entries.toMutableList()
        while (page.hasMore) { page = c.files().listFolderContinue(page.cursor); found += page.entries }
        found.filterIsInstance<FileMetadata>()
    } catch (e: ListFolderErrorException) {
        if (e.errorValue.isPath && e.errorValue.pathValue.isNotFound) emptyList() else throw e
    }

    private fun backupIn(c: DbxClientV2): FileMetadata? = try {
        c.files().getMetadata(BACKUP_PATH) as? FileMetadata
    } catch (e: GetMetadataErrorException) {
        if (e.errorValue.isPath && e.errorValue.pathValue.isNotFound) null else throw e
    }

    /** A backup in Dropbox, by its Dropbox file [id]. [current] is the one each sync updates; [setAside] ones came from another phone or install. */
    data class Backup(val id: String, val savedMs: Long, val sizeBytes: Long, val current: Boolean, val setAside: Boolean)

    /** Every backup there is to restore, the current one first, then newest to oldest. */
    fun backups(): List<Backup> {
        val c = client()
        fun FileMetadata.toBackup(current: Boolean = false, setAside: Boolean = false) = Backup(id, serverModified.time, size, current, setAside)
        val now = backupIn(c)
        // The day's and the month's copy of the same backup are only worth listing once.
        val dated = (filesIn(c, DAILY_FOLDER) + filesIn(c, MONTHLY_FOLDER)).filter { it.contentHash == null || it.contentHash != now?.contentHash }
            .distinctBy { it.contentHash ?: it.id }.map { it.toBackup() }
        return listOfNotNull(now?.toBackup(current = true)) + (dated + filesIn(c, OLDER_FOLDER).map { it.toBackup(setAside = true) }).sortedByDescending { it.savedMs }
    }

    /**
     * Downloads the latest backup, opens it with [passphrase] and looks inside, the way a new phone
     * would. Nothing on this phone changes. Throws with the reason if it can't be opened.
     */
    fun testBackup(passphrase: String): BackupContents {
        val latest = backupIn(client()) ?: throw IllegalStateException("there's no backup in Dropbox yet.")
        return withScratch { plain, sealed ->
            sealed.outputStream().use { client().files().download(latest.id).download(it) }
            try {
                BackupCrypto.decrypt(sealed, plain, passphrase.toCharArray())
            } catch (e: GeneralSecurityException) {
                throw IllegalArgumentException("that passphrase doesn't open it.", e)
            }
            BackupContents.read(plain, AppDatabase.VERSION)
        }
    }

    /**
     * Downloads a backup and checks it, ready to replace this phone's data the next time
     * LifeData starts. Until then nothing on the phone has changed.
     */
    fun restore(backup: Backup, passphrase: String): String {
        val db = context.getDatabasePath(AppDatabase.NAME)
        withScratch { _, sealed ->
            sealed.outputStream().use { client().files().download(backup.id).download(it) }
            val plain = RestoreFiles.scratch(db)
            try {
                BackupCrypto.decrypt(sealed, plain, passphrase.toCharArray())
                RestoreFiles.stage(db, plain, AppDatabase.VERSION)
            } catch (e: GeneralSecurityException) {
                throw IllegalArgumentException("that passphrase doesn't open this backup.", e)
            } finally {
                plain.delete()
            }
        }
        prefs.backupPassphrase = passphrase
        prefs.backupLinked = backup.current
        Upgrades.again(context)
        app.lifedata.connect.SleepSync.forget(context)
        return "Restored. LifeData will now close; open it again."
    }

    fun canUndoRestore() = RestoreFiles.canUndo(context.getDatabasePath(AppDatabase.NAME))

    /** Goes back to what was on this phone before the last restore. */
    fun undoRestore(): String {
        RestoreFiles.stageUndo(context.getDatabasePath(AppDatabase.NAME))
        prefs.backupLinked = false
        Upgrades.again(context)
        app.lifedata.connect.SleepSync.forget(context)
        return "Going back to what was here before. LifeData will now close; open it again."
    }

    /** After "Delete all my data": forgets the local copies, and leaves the one in Dropbox alone from now on. */
    fun dataDeleted() {
        prefs.backupLinked = false
        RestoreFiles.forget(context.getDatabasePath(AppDatabase.NAME))
    }

    private fun upload(c: DbxClientV2, path: String, bytes: ByteArray) {
        c.files().uploadBuilder(path).withMode(WriteMode.OVERWRITE).withMute(true).uploadAndFinish(bytes.inputStream())
    }

    /** Dropbox takes at most 150 MB in one go, so a large file is sent in parts. */
    private fun upload(c: DbxClientV2, path: String, file: File) = file.inputStream().use { from ->
        val size = file.length()
        if (size <= PART_BYTES) {
            c.files().uploadBuilder(path).withMode(WriteMode.OVERWRITE).withMute(true).uploadAndFinish(from)
            return@use
        }
        val session = c.files().uploadSessionStart().uploadAndFinish(from, PART_BYTES).sessionId
        var sent = PART_BYTES
        while (size - sent > PART_BYTES) {
            c.files().uploadSessionAppendV2(UploadSessionCursor(session, sent)).uploadAndFinish(from, PART_BYTES)
            sent += PART_BYTES
        }
        val commit = CommitInfo.newBuilder(path).withMode(WriteMode.OVERWRITE).withMute(true).build()
        c.files().uploadSessionFinish(UploadSessionCursor(session, sent), commit).uploadAndFinish(from, size - sent)
    }

    /** Two files to work in, gone again afterwards: the first is for data that isn't encrypted. */
    private inline fun <T> withScratch(work: (plain: File, sealed: File) -> T): T {
        val plain = File(context.noBackupFilesDir, "backup-plain.tmp"); val sealed = File(context.noBackupFilesDir, "backup-sealed.tmp")
        try { return work(plain, sealed) } finally { plain.delete(); sealed.delete() }
    }

    companion object {
        /** One at a time: the nightly sync and "Sync now" would write the same files. */
        private val syncing = Mutex()
        private const val PART_BYTES = 64L * 1024 * 1024
        const val BACKUP_PATH = "/backup/lifedata-backup.ldbak"
        private const val DAILY_FOLDER = "/backup/daily"
        private const val MONTHLY_FOLDER = "/backup/monthly"
        private const val OLDER_FOLDER = "/backup/older"
        private val OLDER_NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")
    }
}
