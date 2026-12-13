package app.lifedata.sync

import android.content.Context
import app.lifedata.BuildConfig
import app.lifedata.LifeDataApp
import app.lifedata.core.Exporters
import app.lifedata.data.AppDatabase
import com.dropbox.core.DbxRequestConfig
import com.dropbox.core.android.Auth
import com.dropbox.core.oauth.DbxCredential
import com.dropbox.core.v2.DbxClientV2
import com.dropbox.core.v2.files.WriteMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * Copies your data into the LifeData app folder in Dropbox:
 *   exports/lifedata.csv, exports/lifedata.geojson  - everything, rewritten each sync
 *   gpx/YYYY-MM-DD.gpx                              - one route file per day (last 7 days)
 *   backup/lifedata-backup.ldbak                    - encrypted full database (if a passphrase is set)
 * The phone stays the master copy; Dropbox gets copies.
 */
class DropboxSync(private val context: Context) {
    private val prefs = SyncPrefs(context)
    private val config = DbxRequestConfig.newBuilder("LifeData-Android/0.1").build()

    val isConfigured get() = BuildConfig.DROPBOX_APP_KEY.isNotBlank()
    val isConnected get() = prefs.dropboxCredential != null

    /** Opens the Dropbox app or browser to sign in. Call [finishSignIn] from onResume. */
    fun startSignIn() {
        Auth.startOAuth2PKCE(context, BuildConfig.DROPBOX_APP_KEY, config, listOf("files.content.write", "files.content.read"))
    }

    /** Returns true if a sign-in just completed. */
    fun finishSignIn(): Boolean {
        val cred = Auth.getDbxCredential() ?: return false
        prefs.dropboxCredential = DbxCredential.Writer.writeToString(cred)
        SyncWorker.schedule(context)
        MileageLogWorker.schedule(context)
        return true
    }

    fun disconnect() {
        prefs.dropboxCredential = null
        SyncWorker.cancel(context)
        MileageLogWorker.cancel(context)
    }

    internal fun client(): DbxClientV2 {
        val cred = DbxCredential.Reader.readFully(prefs.dropboxCredential ?: error("Dropbox isn't connected"))
        return DbxClientV2(config, cred)
    }

    suspend fun syncNow(): String {
        val app = context.applicationContext as LifeDataApp
        val c = client()
        val zone = ZoneId.systemDefault()
        val rows = app.repo.exportRows()
        upload(c, "/exports/lifedata.csv", Exporters.csv(rows).toByteArray())
        upload(c, "/exports/lifedata.geojson", Exporters.geoJson(rows).toByteArray())
        var gpxDays = 0
        val today = LocalDate.now(zone)
        for (i in 0..6) {
            val d = today.minusDays(i.toLong())
            val from = d.atStartOfDay(zone).toInstant().toEpochMilli()
            val to = d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val pts = app.repo.exportPoints(from, to)
            if (pts.isNotEmpty()) {
                upload(c, "/gpx/$d.gpx", Exporters.gpx(pts, "LifeData $d").toByteArray()); gpxDays++
            }
        }
        val backedUp = prefs.backupPassphrase?.let { pass ->
            upload(c, BACKUP_PATH, BackupCrypto.encrypt(databaseBytes(app.db), pass.toCharArray())); true
        } ?: false
        runCatching { MileageLogImport(context).run() }
        val msg = "Synced ${rows.size} visits and trips, $gpxDays GPX days" + if (backedUp) ", encrypted backup" else ""
        prefs.lastSyncMs = System.currentTimeMillis()
        prefs.lastSyncResult = msg
        return msg
    }

    /** Downloads the encrypted backup and replaces this phone's database with it. */
    fun restore(passphrase: String): String {
        val out = ByteArrayOutputStream()
        client().files().download(BACKUP_PATH).download(out)
        val plain = BackupCrypto.decrypt(out.toByteArray(), passphrase.toCharArray())
        val app = context.applicationContext as LifeDataApp
        val dbFile = context.getDatabasePath(AppDatabase.NAME)
        app.db.close()
        File(dbFile.path + "-wal").delete()
        File(dbFile.path + "-shm").delete()
        dbFile.writeBytes(plain)
        prefs.backupPassphrase = passphrase
        return "Restored. LifeData will now close; open it again."
    }

    private fun upload(c: DbxClientV2, path: String, bytes: ByteArray) {
        c.files().uploadBuilder(path).withMode(WriteMode.OVERWRITE).withMute(true).uploadAndFinish(bytes.inputStream())
    }

    private fun databaseBytes(db: AppDatabase): ByteArray {
        // Fold the write-ahead log into the main file so one file is a complete copy.
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() }
        return context.getDatabasePath(AppDatabase.NAME).readBytes()
    }

    companion object {
        const val BACKUP_PATH = "/backup/lifedata-backup.ldbak"
    }
}
