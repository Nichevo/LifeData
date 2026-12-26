package app.lifedata.data

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import app.lifedata.core.ChangeSet
import app.lifedata.core.ChangeWhat
import app.lifedata.core.Fields
import app.lifedata.core.RowChange
import app.lifedata.core.Span
import app.lifedata.core.Spans
import app.lifedata.core.span
import kotlinx.coroutines.flow.Flow
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** How long a change can be undone for. After that it's final. */
const val UNDO_DAYS = 30L
private const val UNDO_MS = UNDO_DAYS * 86_400_000L

/** Everything a correction can touch. */
private val TABLES = listOf("visits", "trips", "places", "removed", "categories", "goals", "route_rules", "journey_marks", "away_edits", "tags", "day_tags", "home_work")
/** Too big to copy each time, and only deleting a day touches them: the column that says when, by table. */
private val BIG_TABLES = mapOf("points" to "timeMs", "activities" to "timeMs", "sleeps" to "wokeMs")

/** Told by a correction as it's made, for the note kept about it. */
internal class Noting(/** The id of what it's about. */ var about: Long? = null, /** Nothing to undo after all. */ var skip: Boolean = false)

/**
 * Runs [block] and keeps a note of every row it adds, changes or deletes, so that it can be undone.
 * [day] is needed when it deletes what the phone recorded then. Call inside a transaction, with
 * [dataLock] held.
 */
internal suspend fun <T> AppDatabase.noting(what: ChangeWhat, day: Span? = null, block: suspend (Noting) -> T): T {
    val sql = openHelper.writableDatabase
    val big = if (day == null) emptyMap() else BIG_TABLES
    fun rowsOf(table: String) = "SELECT * FROM $table" + big[table]?.let { " WHERE $it >= ${day!!.startMs} AND $it < ${day.endMs}" }.orEmpty()
    val tables = TABLES + big.keys
    // Copied and compared by SQLite itself, which takes a few milliseconds even for years of visits.
    tables.forEach { sql.execSQL("DROP TABLE IF EXISTS temp.was_$it"); sql.execSQL("CREATE TEMP TABLE was_$it AS ${rowsOf(it)}") }
    val note = Noting()
    val result = block(note)
    val rows = tables.flatMap { t ->
        ChangeSet.rows(t, sql.rows("SELECT * FROM temp.was_$t EXCEPT ${rowsOf(t)}"), sql.rows("${rowsOf(t)} EXCEPT SELECT * FROM temp.was_$t"))
    }
    tables.forEach { sql.execSQL("DROP TABLE temp.was_$it") }
    val now = System.currentTimeMillis()
    changes().deleteOlderThan(now - UNDO_MS)
    if (rows.isNotEmpty() && !note.skip) {
        val tops = sql.rows("SELECT name, seq FROM sqlite_sequence").associate { it["name"] as String to it["seq"] as Long }
        changes().insert(ChangeEntity(atMs = now, what = what.name, data = zip(ChangeSet(rows, tops, note.about).encode())))
    }
    return result
}

/** A change in the list, newest first. [under] is a later one that has to be undone before it. */
class Noted(val id: Long, val atMs: Long, val what: ChangeWhat, val set: ChangeSet, val undoneMs: Long?, val under: Noted?)

fun Repository.changesFlow(now: Long = System.currentTimeMillis()): Flow<List<ChangeEntity>> = db.changes().since(now - UNDO_MS)

/** [changes] unpacked, the newest first. */
fun noted(changes: List<ChangeEntity>): List<Noted> {
    val out = ArrayList<Noted>()
    for (c in changes.sortedByDescending { it.id }) {
        val what = ChangeWhat.entries.firstOrNull { it.name == c.what } ?: continue
        val set = runCatching { ChangeSet.decode(unzip(c.data)) }.getOrNull() ?: continue
        out += Noted(c.id, c.atMs, what, set, c.undoneMs, if (c.undoneMs != null) null else out.firstOrNull { it.undoneMs == null && set.isUnder(it.set) })
    }
    return out
}

/**
 * Puts back what the change with this [id] touched, exactly as it was. Anything about the same rows
 * that it didn't change, such as a town looked up since, is left alone. False if a later change has
 * to be undone first, or it's too old.
 */
suspend fun Repository.undoChange(id: Long, now: Long = System.currentTimeMillis()): Boolean = edit {
    val saved = db.changes().sinceNow(now - UNDO_MS)
    val row = saved.firstOrNull { it.id == id && it.undoneMs == null } ?: return@edit false
    val change = noted(saved).firstOrNull { it.id == id && it.under == null }?.set ?: return@edit false
    val sql = db.openHelper.writableDatabase
    change.rows.filter { it.added }.forEach { sql.execSQL("DELETE FROM ${it.table} WHERE id = ${it.id}") }
    for (r in change.rows) {
        val before = r.before ?: continue
        val there = sql.rows("SELECT id FROM ${r.table} WHERE id = ${r.id}").isNotEmpty()
        when {
            there && r.after != null -> sql.update(r.table, r.id, r.after!!.keys.associateWith { before[it] })
            // Taken out since by something other than you, such as detection going over that day again.
            !there && !(r.table == "sleeps" && sleptAgain(before)) -> sql.insert(r.table, before)
        }
    }
    db.clearFor(change)
    db.changes().update(row.copy(undoneMs = now))
    true
}

/** Health Connect has given that night again since. */
private suspend fun Repository.sleptAgain(row: Fields) = row.span()?.let { s -> db.sleeps().allNow().any { Span(it.startMs, it.endMs).overlaps(s) } } == true

/**
 * What detection and the mileage app have put in the time [change] was about since it was made gives
 * way to what was just put back, except that car trips keep the times their own app gave them.
 */
private suspend fun AppDatabase.clearFor(change: ChangeSet) {
    fun RowChange.isBack() = before != null && (gone || changed("startMs") || changed("endMs"))
    fun since(table: String, id: Long) = id > (change.tops[table] ?: Long.MAX_VALUE)
    val visitsBack = change.of("visits").filter { it.isBack() }.mapNotNull { visits().byIdNow(it.id) }
    val tripsBack = change.of("trips").filter { it.isBack() }.mapNotNull { trips().byIdNow(it.id) }
    val back = visitsBack.map { it.span } + tripsBack.map { it.span }
    val mine = change.rows.mapTo(HashSet()) { it.table to it.id }
    for (span in back) {
        for (v in visits().betweenNow(span.startMs, span.endMs)) if (since("visits", v.id) && ("visits" to v.id) !in mine && !v.isKept) cutVisit(v, listOf(span))
        for (t in trips().betweenNow(span.startMs, span.endMs)) if (since("trips", t.id) && ("trips" to t.id) !in mine && t.source == "auto") TripParts.cut(this, t, listOf(span), dropCovered = true)
    }
    suspend fun newCar(span: Span) = trips().betweenNow(span.startMs, span.endMs).filter { it.source == TripEntity.MILEAGE && since("trips", it.id) }.map { it.span }
    visitsBack.filter { !it.isKept }.forEach { v -> newCar(v.span).let { if (it.isNotEmpty()) cutVisit(v, it) } }
    tripsBack.filter { it.source != TripEntity.MILEAGE }.forEach { t -> newCar(t.span).let { if (it.isNotEmpty()) TripParts.cut(this, t, it, dropCovered = true) } }
}

private suspend fun AppDatabase.cutVisit(v: VisitEntity, taken: List<Span>) {
    val parts = Spans.subtract(v.span, taken)
    if (parts.isEmpty()) { visits().delete(v.id); return }
    visits().update(v.copy(startMs = parts[0].startMs, endMs = parts[0].endMs))
    visits().insertAll(parts.drop(1).map { v.copy(id = 0, startMs = it.startMs, endMs = it.endMs) })
}

/** Empties the list, so nothing in it can be undone any more. */
suspend fun Repository.forgetChanges() = edit { db.changes().deleteOlderThan(Long.MAX_VALUE) }

/** Changes too old to undo are gone for good, and so is what was deleted with them. */
suspend fun Repository.trimChanges(now: Long = System.currentTimeMillis()) = db.changes().deleteOlderThan(now - UNDO_MS)

private fun SupportSQLiteDatabase.rows(query: String): List<Fields> = query(query).use { c ->
    val out = ArrayList<Fields>()
    while (c.moveToNext()) out += c.columnNames.withIndex().associate { (i, name) ->
        name to when (c.getType(i)) { Cursor.FIELD_TYPE_NULL -> null; Cursor.FIELD_TYPE_INTEGER -> c.getLong(i); Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i); else -> c.getString(i) }
    }
    out
}

private fun SupportSQLiteDatabase.insert(table: String, row: Fields) =
    execSQL("INSERT INTO $table (${row.keys.joinToString(",") { "`$it`" }}) VALUES (${row.keys.joinToString(",") { "?" }})", row.values.toTypedArray())

private fun SupportSQLiteDatabase.update(table: String, id: Long, fields: Fields) {
    if (fields.isNotEmpty()) execSQL("UPDATE $table SET ${fields.keys.joinToString(",") { "`$it` = ?" }} WHERE id = $id", fields.values.toTypedArray())
}

private fun zip(text: String): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()
private fun unzip(data: ByteArray): String = GZIPInputStream(ByteArrayInputStream(data)).use { it.readBytes().decodeToString() }
