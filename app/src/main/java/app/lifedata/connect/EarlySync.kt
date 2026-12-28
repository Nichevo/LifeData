package app.lifedata.connect

import android.content.Context
import android.util.Log
import app.lifedata.LifeDataApp
import app.lifedata.core.Early
import app.lifedata.core.Span
import app.lifedata.core.Tracked
import app.lifedata.data.keepTracked
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Reads your hours from EARLY, the time tracker. Nothing is ever sent to it but the key. */
object EarlySync {
    private const val DAY_MS = 86_400_000L
    /** Entries you fix later than this are only seen by reading everything again. */
    private const val RECENT_DAYS = 35L
    private const val CHUNK_DAYS = 180L
    private const val OLDEST_DAYS = 3650L
    /** Set once everything has been read. A new name has it all read again, for what wasn't kept before: tags, notes and colours. */
    private const val ALL = "allWithDetails"
    private val turn = Mutex()

    /** Said to you as it is. */
    class Problem(message: String) : Exception(message)

    private fun prefs(c: Context) = c.getSharedPreferences("early", Context.MODE_PRIVATE)
    /** The key stays in this app's own storage on this phone, and isn't in any backup. */
    fun connected(c: Context) = prefs(c).getString("key", null) != null
    fun lastMs(c: Context) = prefs(c).getLong("last", 0)
    fun problem(c: Context): String? = prefs(c).getString("problem", null)
    fun forget(c: Context) = prefs(c).edit().clear().apply()

    /** Activities you've switched on or off, where that differs from the usual: all but breaks are work. */
    private fun chosen(c: Context, activity: String): Boolean? = prefs(c).run { if (contains("work-$activity")) getBoolean("work-$activity", true) else null }
    fun isWork(c: Context, activity: String) = chosen(c, activity) ?: !Early.isBreak(activity)
    fun setWork(c: Context, activity: String, on: Boolean) = prefs(c).edit().putBoolean("work-$activity", on).apply()

    /** Long entries you've said are right. */
    fun fine(c: Context): Set<String> = prefs(c).getStringSet("fine", null).orEmpty()
    fun setFine(c: Context, id: String) = prefs(c).edit().putStringSet("fine", fine(c) + id).apply()

    /** Tries the key, and keeps it if EARLY accepts it. */
    suspend fun connect(c: Context, key: String, secret: String) {
        withContext(Dispatchers.IO) { signIn(key, secret) }
        prefs(c).edit().putString("key", key).putString("secret", secret).remove(ALL).remove("problem").apply()
    }

    /** True if anything changed. The first time, and with [everything], it goes back as far as your data does. */
    suspend fun run(context: Context, everything: Boolean = false): Boolean = turn.withLock {
        val p = prefs(context)
        val key = p.getString("key", null) ?: return@withLock false; val secret = p.getString("secret", null) ?: return@withLock false
        val db = (context.applicationContext as LifeDataApp).db; val repo = (context.applicationContext as LifeDataApp).repo
        val now = System.currentTimeMillis(); val all = everything || !p.getBoolean(ALL, false)
        try {
            val token = withContext(Dispatchers.IO) { signIn(key, secret) }
            var to = now + DAY_MS; var changed = false
            val oldest = if (all) maxOf(db.visits().allNow().minOfOrNull { it.startMs } ?: now, now - OLDEST_DAYS * DAY_MS) else now - RECENT_DAYS * DAY_MS
            while (to > oldest) {
                val from = maxOf(oldest, to - (if (all) CHUNK_DAYS else RECENT_DAYS + 1) * DAY_MS)
                val list: List<Tracked> = withContext(Dispatchers.IO) { Early.entries(call("GET", Early.entriesPath(from, to), token)) { !isWork(context, it) } }
                // Disconnected while it was being read.
                if (!connected(context)) return@withLock changed
                changed = repo.keepTracked(Span(from, to), list) || changed
                to = from
            }
            p.edit().putBoolean(ALL, true).putLong("last", now).remove("problem").apply()
            changed
        } catch (e: CancellationException) { throw e } catch (e: Problem) {
            p.edit().putString("problem", e.message).apply(); false
        } catch (e: IOException) {
            Log.w("LifeData", "Couldn't reach EARLY", e); false // Offline, most likely. It's tried again before long.
        } catch (e: Exception) {
            Log.w("LifeData", "Couldn't read EARLY", e); p.edit().putString("problem", "EARLY sent something LifeData can’t read.").apply(); false
        }
    }

    private fun signIn(key: String, secret: String): String =
        Early.token(call("POST", "/developer/sign-in", null, Early.signIn(key, secret))) ?: throw Problem("EARLY didn’t accept that key.")

    private fun call(method: String, path: String, token: String?, body: String? = null): String {
        val conn = URL(Early.URL + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method; conn.connectTimeout = 10_000; conn.readTimeout = 30_000
            conn.setRequestProperty("Accept", "application/json")
            if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) { conn.doOutput = true; conn.setRequestProperty("Content-Type", "application/json"); conn.outputStream.use { it.write(body.toByteArray()) } }
            val code = conn.responseCode
            if (code in 200..299) return conn.inputStream.bufferedReader().use { it.readText() }
            if (code == 429 || code >= 500) throw IOException("EARLY answered $code")
            throw Problem(if (token == null) "EARLY didn’t accept that key. If you’ve made a newer one, the old one stops working." else "EARLY wouldn’t give your hours (error $code).")
        } finally { conn.disconnect() }
    }
}
