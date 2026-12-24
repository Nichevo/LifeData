package app.lifedata

import app.lifedata.sync.RestoreFiles
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RestoreFilesTest {
    @get:Rule val dir = TemporaryFolder()
    private lateinit var db: File
    private fun wal() = File(db.path + "-wal")

    /** Enough of a database file to be recognised, with [tag] to tell copies apart. */
    private fun database(version: Int, tag: Byte) = ByteArray(200).also {
        "SQLite format 3\u0000".toByteArray().copyInto(it)
        it[63] = version.toByte(); it[150] = tag
    }
    private fun file(bytes: ByteArray) = RestoreFiles.scratch(db).apply { writeBytes(bytes) }
    private fun copy(version: Int, tag: Byte) = file(database(version, tag))
    private fun tag() = db.readBytes()[150].toInt()

    @Before fun start() { db = File(dir.root, "lifedata.db"); db.writeBytes(database(9, 1)); wal().writeText("recent") }

    @Test fun `a restore waits for the next start, and can be undone`() {
        RestoreFiles.stage(db, copy(7, 2), 9)
        assertEquals(1, tag())
        RestoreFiles.applyPending(db)
        assertEquals(2, tag())
        assertFalse(wal().exists(), "the old write-ahead log must not be applied to the restored copy")
        assertTrue(RestoreFiles.canUndo(db))

        RestoreFiles.stageUndo(db); RestoreFiles.applyPending(db)
        assertEquals(1, tag())
        assertEquals("recent", wal().readText())
        // And back again.
        RestoreFiles.stageUndo(db); RestoreFiles.applyPending(db)
        assertEquals(2, tag())
        assertFalse(wal().exists())
    }

    @Test fun `starting normally changes nothing`() {
        RestoreFiles.applyPending(db)
        assertEquals(1, tag()); assertEquals("recent", wal().readText()); assertFalse(RestoreFiles.canUndo(db))
    }

    @Test fun `a swap cut off half way is finished next time`() {
        RestoreFiles.stage(db, copy(9, 2), 9)
        db.renameTo(File(dir.root, "before-restore.db")) // cut off right after the first move
        RestoreFiles.applyPending(db)
        assertEquals(2, tag()); assertFalse(wal().exists())
        RestoreFiles.stageUndo(db); RestoreFiles.applyPending(db)
        assertEquals(1, tag()); assertEquals("recent", wal().readText())
    }

    @Test fun `other files and newer versions are refused before anything changes`() {
        assertFailsWith<IllegalArgumentException> { RestoreFiles.stage(db, file("not a database".toByteArray()), 9) }
        assertFailsWith<IllegalArgumentException> { RestoreFiles.stage(db, copy(10, 2), 9) }
        RestoreFiles.applyPending(db)
        assertEquals(1, tag())
    }

    @Test fun `deleting everything removes the kept copy too`() {
        RestoreFiles.stage(db, copy(9, 2), 9); RestoreFiles.applyPending(db); RestoreFiles.forget(db)
        assertFalse(RestoreFiles.canUndo(db))
        assertEquals(listOf("lifedata.db"), dir.root.list()!!.toList())
    }
}
