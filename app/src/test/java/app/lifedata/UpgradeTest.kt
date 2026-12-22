package app.lifedata

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import app.lifedata.data.AppDatabase
import app.lifedata.data.VisitEntity
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** Opening data saved by the previous version. Room checks the resulting tables against the code as it opens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UpgradeTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test fun `version 8 data opens with its visits as they were`() = runBlocking {
        val name = "upgrade.db"
        AppDatabase.open(context, name).apply { visits().allNow(); close() }
        // Put the tables back to how version 8 had them.
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { old ->
            old.execSQL("DROP TABLE removed")
            old.execSQL("DROP TABLE visits")
            old.execSQL("CREATE TABLE visits (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, startMs INTEGER NOT NULL, endMs INTEGER NOT NULL, placeId INTEGER NOT NULL, categoryOverrideId INTEGER, source TEXT NOT NULL, locked INTEGER NOT NULL, note TEXT)")
            old.execSQL("CREATE INDEX index_visits_startMs ON visits (startMs)")
            old.execSQL("CREATE INDEX index_visits_placeId ON visits (placeId)")
            old.execSQL("INSERT INTO visits VALUES (1, 10, 20, 5, NULL, 'auto', 0, NULL), (2, 20, 30, 5, 3, 'auto', 1, NULL), (3, 30, 40, 6, NULL, 'import', 0, 'hi')")
            old.version = 8
        }
        val db = AppDatabase.open(context, name)
        assertEquals(
            listOf(
                VisitEntity(1, 10, 20, 5),
                VisitEntity(2, 20, 30, 5, categoryOverrideId = 3, locked = true, fixed = VisitEntity.FIXED_BOTH),
                VisitEntity(3, 30, 40, 6, source = "import", note = "hi", fixed = VisitEntity.FIXED_BOTH),
            ),
            db.visits().allNow(),
        )
        assertEquals(emptyList(), db.removed().externalIds())
        db.close()
    }
}
