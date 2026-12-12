package app.lifedata.sync

import android.content.Context

class SyncPrefs(context: Context) {
    private val p = context.getSharedPreferences("sync", Context.MODE_PRIVATE)

    var dropboxCredential: String?
        get() = p.getString("dbxCredential", null)
        set(v) = p.edit().putString("dbxCredential", v).apply()

    /** Stored only on this phone (app-private); needed again to restore on a new phone. */
    var backupPassphrase: String?
        get() = p.getString("backupPass", null)
        set(v) = p.edit().putString("backupPass", v).apply()

    var lastSyncMs: Long
        get() = p.getLong("lastSync", 0)
        set(v) = p.edit().putLong("lastSync", v).apply()

    var lastSyncResult: String?
        get() = p.getString("lastResult", null)
        set(v) = p.edit().putString("lastResult", v).apply()

    var appLock: Boolean
        get() = p.getBoolean("appLock", false)
        set(v) = p.edit().putBoolean("appLock", v).apply()
}
