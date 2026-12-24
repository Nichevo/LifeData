package app.lifedata

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import app.lifedata.data.AppDatabase
import app.lifedata.data.TripEntity
import app.lifedata.data.VisitEntity
import app.lifedata.sync.BackupContents
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull

/** "Test my backup" has to say yes only to a backup that could really be restored. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BackupContentsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var copy: File

    @Before fun aBackup() = runBlocking<Unit> {
        AppDatabase.open(context, "backup.db").apply {
            visits().insertAll(listOf(VisitEntity(1, 10, 20, 5), VisitEntity(2, 30, 40, 6)))
            trips().insertAll(listOf(TripEntity(1, 40, 55, 900.0, "WALKING")))
            close()
        }
        copy = context.getDatabasePath("backup.db")
        // As a backup is: one file, with everything in it.
        SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READWRITE).use { db -> db.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() } }
    }

    private fun version() = SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version }

    @Test fun `a good one is counted`() = assertEquals(BackupContents(visits = 2, trips = 1, lastMs = 55), BackupContents.read(copy, version()))

    @Test fun `an empty one has no last day`() {
        SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("DELETE FROM visits"); it.execSQL("DELETE FROM trips") }
        val c = BackupContents.read(copy, version())
        assertEquals(0, c.visits + c.trips); assertNull(c.lastMs)
    }

    @Test fun `one from a newer LifeData isn't said to be fine`() { val v = version(); assertFails { BackupContents.read(copy, v - 1) } }

    @Test fun `something that isn't a backup isn't said to be fine`() {
        copy.writeBytes(ByteArray(5_000) { 7 })
        assertFails { BackupContents.read(copy, 99) }
    }

    @Test fun `one cut short isn't said to be fine`() {
        val v = version()
        copy.writeBytes(copy.readBytes().let { it.copyOf(it.size / 2) })
        assertFails { BackupContents.read(copy, v) }
    }
}
