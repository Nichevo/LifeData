package app.lifedata.sync

import android.database.sqlite.SQLiteDatabase
import java.io.File

/** What a backup holds: enough to know it's yours, whole and up to date. */
data class BackupContents(val visits: Long, val trips: Long, /** The end of the last visit or trip, or null if there are none. */ val lastMs: Long?) {
    companion object {
        /** Opens a decrypted copy and counts what's in it. Throws if it's damaged, or isn't one this app could restore. */
        fun read(copy: File, newestVersion: Int): BackupContents {
            RestoreFiles.mustOpen(copy, newestVersion)
            try {
                SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                    fun <T> one(sql: String, read: (android.database.Cursor) -> T): T = db.rawQuery(sql, null).use { it.moveToFirst(); read(it) }
                    check(one("PRAGMA quick_check(1)") { it.getString(0) } == "ok") { "the backup is damaged." }
                    return BackupContents(
                        one("SELECT COUNT(*) FROM visits") { it.getLong(0) },
                        one("SELECT COUNT(*) FROM trips") { it.getLong(0) },
                        one("SELECT MAX(e) FROM (SELECT MAX(endMs) AS e FROM visits UNION ALL SELECT MAX(endMs) FROM trips)") { if (it.isNull(0)) null else it.getLong(0) },
                    )
                }
            } finally {
                listOf("-wal", "-shm", "-journal").forEach { File(copy.path + it).delete() }
            }
        }
    }
}
