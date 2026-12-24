package app.lifedata.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException

/** One-off tidying after an update, for data that earlier builds left in a state this one no longer makes. */
object Upgrades {
    private fun prefs(context: Context) = context.getSharedPreferences("upgrades", Context.MODE_PRIVATE)

    suspend fun run(context: Context, repo: Repository) {
        once(context, "overlaps") { repo.mendOverlaps() }
        once(context, "legs") { repo.cutIntoLegs() }
        once(context, "names") {
            // Names you'd said were fine used to be kept outside the database, so backups missed them.
            val old = context.getSharedPreferences("needsALook", Context.MODE_PRIVATE)
            old.getStringSet("named", null).orEmpty().mapNotNull { it.toLongOrNull() }.forEach { repo.nameIsFine(it) }
            old.edit().clear().apply()
        }
    }

    /** A backup being restored can come from an earlier build, so go over it too. */
    fun again(context: Context) { prefs(context).edit().clear().commit() }

    private suspend fun once(context: Context, name: String, step: suspend () -> Unit) {
        if (prefs(context).getBoolean(name, false)) return
        try {
            step()
            prefs(context).edit().putBoolean(name, true).apply()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("LifeData", "Tidying $name failed", e) }
    }
}
