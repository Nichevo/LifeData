package app.lifedata.sync

import java.io.File

/**
 * Swaps a restored backup in while the database is closed. A restore only puts the new copy
 * beside the current one; the swap happens the next time LifeData starts, before anything has
 * opened the database. What was on the phone is kept, so a restore can be undone.
 */
object RestoreFiles {
    private val PARTS = listOf("", "-wal", "-shm")
    private const val HEADER = "SQLite format 3\u0000"

    private fun waiting(db: File) = File(db.parentFile, "restore-waiting.db")
    private fun before(db: File) = File(db.parentFile, "before-restore.db")
    private fun File.part(p: String) = File(path + p)

    /** The database version inside a copy, or null if it isn't a database. */
    fun versionOf(copy: File): Int? {
        val bytes = copy.inputStream().use { i -> ByteArray(100).let { b -> var n = 0; while (n < b.size) { val r = i.read(b, n, b.size - n); if (r < 0) break; n += r }; b.copyOf(n) } }
        if (bytes.size < 100 || String(bytes, 0, 16, Charsets.ISO_8859_1) != HEADER) return null
        return (60..63).fold(0) { v, i -> (v shl 8) or (bytes[i].toInt() and 0xFF) }
    }

    /** Somewhere on the same disk as the database to put a copy together before [stage]. */
    fun scratch(db: File) = File(db.parentFile, "restore-part.db")

    /** Leaves [copy] to be swapped in at the next start, moving it there. Throws, changing nothing, if this app couldn't open it. */
    fun stage(db: File, copy: File, newestVersion: Int) {
        mustOpen(copy, newestVersion)
        put(copy, waiting(db))
    }

    /** Throws if this app couldn't open [copy]. */
    fun mustOpen(copy: File, newestVersion: Int) {
        val version = versionOf(copy)
        require(version != null && version > 0) { "That backup isn't a LifeData database." }
        require(version <= newestVersion) { "That backup was made by a newer LifeData. Update the app, then restore it." }
    }

    fun canUndo(db: File) = before(db).exists()

    /** Puts what was here before the last restore back at the next start. */
    fun stageUndo(db: File) {
        check(canUndo(db)) { "There's nothing to go back to." }
        // The main file goes last: it's what marks the copy as complete.
        PARTS.reversed().forEach { p -> if (before(db).part(p).exists()) put(before(db).part(p), waiting(db).part(p)) }
    }

    /** Called before the database is opened. Safe to be cut off at any point and run again. */
    fun applyPending(db: File) {
        if (!waiting(db).exists()) return
        if (db.exists()) {
            PARTS.forEach { before(db).part(it).delete() }
            put(db, before(db))
        }
        PARTS.drop(1).forEach { p -> if (db.part(p).exists()) put(db.part(p), before(db).part(p)) }
        PARTS.reversed().forEach { p -> if (waiting(db).part(p).exists()) put(waiting(db).part(p), db.part(p)) }
    }

    /** Removes the copy kept from before the last restore. */
    fun forget(db: File) = PARTS.forEach { before(db).part(it).delete(); waiting(db).part(it).delete() }

    private fun put(from: File, to: File) {
        to.delete()
        check(from.renameTo(to)) { "Couldn't move ${from.name}" }
    }
}
