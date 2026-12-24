package app.lifedata.sync

import android.content.Context
import java.time.LocalDate
import java.time.temporal.ChronoUnit

class SyncPrefs(context: Context) {
    private val p = context.getSharedPreferences("sync", Context.MODE_PRIVATE)

    var dropboxCredential: String?
        get() = p.getString("dbxCredential", null)
        set(v) = p.edit().putString("dbxCredential", v).apply()

    /** Stored only on this phone (app-private); needed again to restore on a new phone. */
    var backupPassphrase: String?
        get() = p.getString("backupPass", null)
        set(v) = p.edit().putString("backupPass", v).apply()

    /** Set from opening Dropbox's sign-in until it's answered, so an old answer isn't taken for a new one. */
    var awaitingSignIn: Boolean
        get() = p.getBoolean("awaitingSignIn", false)
        set(v) = p.edit().putBoolean("awaitingSignIn", v).apply()

    /**
     * True once the backup in Dropbox is this phone's own (it made it, or was restored from it).
     * Until then it may be the only copy of an earlier phone's data, and mustn't be overwritten.
     */
    var backupLinked: Boolean
        get() = p.getBoolean("backupLinked", lastSyncMs > 0 && backupPassphrase != null)
        set(v) = p.edit().putBoolean("backupLinked", v).apply()

    var lastSyncMs: Long
        get() = p.getLong("lastSync", 0)
        set(v) = p.edit().putLong("lastSync", v).apply()

    var lastSyncResult: String?
        get() = p.getString("lastResult", null)
        set(v) = p.edit().putString("lastResult", v).apply()

    /** Why the last sync failed, or null if it didn't. */
    var syncProblem: String?
        get() = p.getString("syncProblem", null)
        set(v) = p.edit().putString("syncProblem", v).apply()

    /** Notes that a sync worked on [day]. */
    fun synced(day: LocalDate) {
        val days = p.getStringSet("syncDays", null).orEmpty().filter { it > day.minusDays(14).toString() } + day.toString()
        p.edit().putStringSet("syncDays", days.toSet()).putString("syncDaysFrom", p.getString("syncDaysFrom", null) ?: day.toString()).apply()
    }

    /** On how many of the 7 days up to [today] a sync worked, or null until that many have been watched. */
    fun syncedInWeek(today: LocalDate): Int? {
        val from = p.getString("syncDaysFrom", null)?.let(LocalDate::parse) ?: return null
        if (ChronoUnit.DAYS.between(from, today) < 6) return null
        return p.getStringSet("syncDays", null).orEmpty().count { it > today.minusDays(7).toString() }
    }

    /** When this phone last made a backup, and how big it was. */
    var lastBackupMs: Long
        get() = p.getLong("lastBackup", 0)
        set(v) = p.edit().putLong("lastBackup", v).apply()

    var lastBackupBytes: Long
        get() = p.getLong("lastBackupBytes", 0)
        set(v) = p.edit().putLong("lastBackupBytes", v).apply()

    /** Dropbox folder the mileage app writes to, as LifeData sees it; null = look in the usual places. */
    var mileageFolder: String?
        get() = p.getString("mileageFolder", null)
        set(v) = p.edit().putString("mileageFolder", v).apply()

    var mileageResult: String?
        get() = p.getString("mileageResult", null)
        set(v) = p.edit().putString("mileageResult", v).apply()

    var mileageLastMs: Long
        get() = p.getLong("mileageLast", 0)
        set(v) = p.edit().putLong("mileageLast", v).apply()

    var appLock: Boolean
        get() = p.getBoolean("appLock", false)
        set(v) = p.edit().putBoolean("appLock", v).apply()
}
