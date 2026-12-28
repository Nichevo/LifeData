package app.lifedata

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import app.lifedata.data.AppDatabase
import app.lifedata.data.CategoryEntity
import app.lifedata.data.HomeWorkEntity
import app.lifedata.data.OutageEntity
import app.lifedata.data.PlaceEntity
import app.lifedata.data.Repository
import app.lifedata.data.TrackedEntity
import app.lifedata.data.TripEntity
import app.lifedata.data.VisitEntity
import app.lifedata.data.undoChange
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Opening data saved by the previous version. Room checks the resulting tables against the code as it opens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UpgradeTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    /** Takes out what version 14 added: time asleep. */
    private fun withoutVersion14(old: SQLiteDatabase) { withoutVersion15(old); old.execSQL("DROP TABLE sleeps") }

    /** Takes out what version 15 added: tags, and what can be undone. */
    private fun withoutVersion15(old: SQLiteDatabase) {
        withoutVersion16(old)
        listOf("tags", "day_tags", "changes").forEach { old.execSQL("DROP TABLE $it") }
        listOf("visits", "trips", "away_edits").forEach { dropColumns(old, it, "tags") }
    }

    /** Takes out what version 16 added: days worked from home. */
    private fun withoutVersion16(old: SQLiteDatabase) { withoutVersion17(old); old.execSQL("DROP TABLE home_work") }

    /** Takes out what version 17 added: entries from a time tracker. */
    private fun withoutVersion17(old: SQLiteDatabase) { withoutVersion18(old); old.execSQL("DROP TABLE tracked") }

    /** Takes out what version 18 added: what a tracked entry was about. */
    private fun withoutVersion18(old: SQLiteDatabase) = dropColumns(old, "tracked", "tags", "note", "colorArgb")

    /** Makes the table again without [columns], because this SQLite can't drop them. Once for each table: doing it again fails. */
    private fun dropColumns(old: SQLiteDatabase, table: String, vararg columns: String) {
        fun texts(sql: String) = old.rawQuery(sql, null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        val create = texts("SELECT sql FROM sqlite_master WHERE type = 'table' AND name = '$table'").single()
        val indexes = texts("SELECT sql FROM sqlite_master WHERE type = 'index' AND tbl_name = '$table' AND sql IS NOT NULL")
        val without = columns.fold(create) { sql, c -> sql.replace(Regex(", *`$c` [^,)]*"), "").also { check(it != sql) { create } } }
        old.execSQL("ALTER TABLE $table RENAME TO before_$table")
        old.execSQL(without)
        val kept = old.rawQuery("SELECT * FROM $table", null).use { it.columnNames.joinToString() }
        old.execSQL("INSERT INTO $table ($kept) SELECT $kept FROM before_$table")
        old.execSQL("DROP TABLE before_$table")
        indexes.forEach { old.execSQL(it) }
    }

    @Test fun `version 17 data opens with its tracked entries as they were`() = runBlocking {
        val name = "upgrade17.db"; val row = TrackedEntity(1, "a", 10, 20, "Planning", true)
        AppDatabase.open(context, name).apply { tracked().insertAll(listOf(row)); close() }
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { old ->
            withoutVersion18(old)
            old.version = 17
        }
        val db = AppDatabase.open(context, name)
        assertEquals(listOf(row), db.tracked().allNow())
        db.close()
    }

    @Test fun `version 16 data opens with its days worked from home, and nothing tracked yet`() = runBlocking {
        val name = "upgrade16.db"; val row = HomeWorkEntity(1, 20_000, true, 510, 1020, 5)
        AppDatabase.open(context, name).apply { homeWork().insert(row); close() }
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { old ->
            withoutVersion17(old)
            old.version = 16
        }
        val db = AppDatabase.open(context, name)
        assertEquals(listOf(row), db.homeWork().allNow())
        assertEquals(emptyList(), db.tracked().allNow())
        db.close()
    }

    @Test fun `version 15 data opens with no days worked from home yet`() = runBlocking {
        val name = "upgrade15.db"
        AppDatabase.open(context, name).apply { visits().insertAll(listOf(VisitEntity(1, 10, 20, 5))); close() }
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { old ->
            withoutVersion16(old)
            old.version = 15
        }
        val db = AppDatabase.open(context, name)
        assertEquals(listOf(VisitEntity(1, 10, 20, 5)), db.visits().allNow())
        assertEquals(emptyList(), db.homeWork().allNow())
        db.close()
    }

    @Test fun `version 14 data opens untagged, and changes to it can be undone`() = runBlocking {
        val name = "upgrade14.db"
        AppDatabase.open(context, name).apply { visits().insertAll(listOf(VisitEntity(1, 10, 20, 5, note = "hi"))); trips().insertAll(listOf(TripEntity(2, 20, 30, 1500.0, "WALKING"))); close() }
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { old ->
            withoutVersion15(old)
            old.version = 14
        }
        val db = AppDatabase.open(context, name)
        val visits = listOf(VisitEntity(1, 10, 20, 5, note = "hi"))
        assertEquals(visits, db.visits().allNow())
        assertEquals(listOf(TripEntity(2, 20, 30, 1500.0, "WALKING")), db.trips().allNow())
        val repo = Repository(db)
        repo.deleteVisit(visits[0]); assertEquals(emptyList(), db.visits().allNow())
        assertTrue(repo.undoChange(db.changes().sinceNow(0).single().id)); assertEquals(visits, db.visits().allNow())
        db.close()
    }

    @Test fun `version 13 data opens with nothing asleep yet`() = runBlocking {
        val name = "upgrade13.db"
        AppDatabase.open(context, name).apply { visits().insertAll(listOf(VisitEntity(1, 10, 20, 5))); close() }
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { old ->
            withoutVersion14(old)
            old.version = 13
        }
        val db = AppDatabase.open(context, name)
        assertEquals(listOf(VisitEntity(1, 10, 20, 5)), db.visits().allNow())
        assertEquals(emptyList(), db.sleeps().allNow())
        db.close()
    }

    /** Takes out what version 13 added: rules for routes, pauses, and what's remembered about groups you change. */
    private fun withoutVersion13(old: SQLiteDatabase) {
        old.execSQL("DROP TABLE route_rules")
        old.execSQL("DROP TABLE categories")
        old.execSQL("CREATE TABLE categories (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, parentId INTEGER, colorArgb INTEGER NOT NULL)")
        old.execSQL("INSERT INTO categories VALUES (3, 'Social', NULL, 7), (9, 'Friends', 3, 8)")
        old.execSQL("DROP TABLE outages")
        old.execSQL("CREATE TABLE outages (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, startMs INTEGER NOT NULL, endMs INTEGER NOT NULL)")
        old.execSQL("CREATE INDEX index_outages_startMs ON outages (startMs)")
        old.execSQL("INSERT INTO outages VALUES (1, 100, 200)")
    }

    @Test fun `version 12 data opens with its groups and outages as they were`() = runBlocking {
        val name = "upgrade12.db"
        AppDatabase.open(context, name).apply { visits().allNow(); close() }
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { old ->
            withoutVersion14(old); withoutVersion13(old)
            old.version = 12
        }
        val db = AppDatabase.open(context, name)
        assertEquals(listOf(CategoryEntity(3, "Social", null, 7), CategoryEntity(9, "Friends", 3, 8)), db.categories().allNow())
        assertEquals(listOf(OutageEntity(1, 100, 200)), db.outages().between(0, Long.MAX_VALUE))
        assertEquals(emptyList(), db.routeRules().allNow())
        db.close()
    }

    /** Takes out what version 12 added: time with GPS on, and what you've said about journeys and trips away. */
    private fun withoutVersion12(old: SQLiteDatabase) = listOf("gps_on", "journey_marks", "away_edits").forEach { old.execSQL("DROP TABLE $it") }

    @Test fun `version 11 data opens with its trips as they were`() = runBlocking {
        val name = "upgrade11.db"
        val trip = TripEntity(7, 100, 200, 1500.0, "WALKING", "manual", title = "Lunch")
        AppDatabase.open(context, name).apply { trips().insertAll(listOf(trip)); close() }
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { old ->
            withoutVersion14(old); withoutVersion13(old); withoutVersion12(old)
            old.version = 11
        }
        val db = AppDatabase.open(context, name)
        assertEquals(listOf(trip), db.trips().allNow())
        assertEquals(emptyList(), db.gpsOn().since(0))
        assertEquals(emptyList(), db.journeyMarks().allNow())
        db.close()
    }

    /** Takes out what version 11 added: the pauses in a joined trip, and whether a place's name is fine. */
    private fun withoutVersion11(old: SQLiteDatabase) {
        old.execSQL("DROP TABLE trips")
        old.execSQL("CREATE TABLE trips (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, startMs INTEGER NOT NULL, endMs INTEGER NOT NULL, distanceM REAL NOT NULL, mode TEXT NOT NULL, source TEXT NOT NULL, externalId TEXT, revision TEXT, title TEXT, extJson TEXT)")
        old.execSQL("CREATE INDEX index_trips_startMs ON trips (startMs)")
        old.execSQL("INSERT INTO trips VALUES (7, 100, 200, 1500.0, 'WALKING', 'manual', NULL, NULL, 'Lunch', NULL)")
        old.execSQL("DROP TABLE places")
        old.execSQL("CREATE TABLE places (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL, radiusM REAL NOT NULL, categoryId INTEGER, googlePlaceId TEXT, isPrivate INTEGER NOT NULL, categoryUserSet INTEGER NOT NULL, osmType TEXT, city TEXT, country TEXT, area TEXT, zones TEXT, zone TEXT)")
        old.execSQL("CREATE INDEX index_places_googlePlaceId ON places (googlePlaceId)")
        old.execSQL("INSERT INTO places VALUES (5, 'Library', 1.5, 2.5, 60.0, 3, NULL, 0, 1, 'amenity/library', 'Town', 'Country', NULL, NULL, 'Asia/Tokyo')")
    }

    @Test fun `version 10 data opens with its places and trips as they were`() = runBlocking {
        val name = "upgrade10.db"
        AppDatabase.open(context, name).apply { visits().allNow(); close() }
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { old ->
            withoutVersion14(old); withoutVersion13(old); withoutVersion12(old); withoutVersion11(old)
            old.version = 10
        }
        val db = AppDatabase.open(context, name)
        assertEquals(
            listOf(PlaceEntity(5, "Library", 1.5, 2.5, 60.0, 3, categoryUserSet = true, osmType = "amenity/library", city = "Town", country = "Country", zone = "Asia/Tokyo")),
            db.places().allNow(),
        )
        assertEquals(listOf(TripEntity(7, 100, 200, 1500.0, "WALKING", "manual", title = "Lunch")), db.trips().allNow())
        db.close()
    }

    /** Takes out what version 10 added: outages, and each place's time zone. */
    private fun withoutVersion10(old: SQLiteDatabase) {
        old.execSQL("DROP TABLE outages")
        old.execSQL("DROP TABLE places")
        old.execSQL("CREATE TABLE places (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL, radiusM REAL NOT NULL, categoryId INTEGER, googlePlaceId TEXT, isPrivate INTEGER NOT NULL, categoryUserSet INTEGER NOT NULL, osmType TEXT, city TEXT, country TEXT, area TEXT, zones TEXT)")
        old.execSQL("CREATE INDEX index_places_googlePlaceId ON places (googlePlaceId)")
        old.execSQL("INSERT INTO places VALUES (5, 'Library', 1.5, 2.5, 60.0, 3, NULL, 0, 1, 'amenity/library', 'Town', 'Country', NULL, NULL)")
    }

    @Test fun `version 9 data opens with its places as they were`() = runBlocking {
        val name = "upgrade9.db"
        AppDatabase.open(context, name).apply { visits().allNow(); close() }
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { old ->
            withoutVersion14(old); withoutVersion13(old); withoutVersion12(old); withoutVersion11(old); withoutVersion10(old)
            old.version = 9
        }
        val db = AppDatabase.open(context, name)
        assertEquals(
            listOf(PlaceEntity(5, "Library", 1.5, 2.5, 60.0, 3, categoryUserSet = true, osmType = "amenity/library", city = "Town", country = "Country")),
            db.places().allNow(),
        )
        assertEquals(emptyList(), db.outages().between(0, Long.MAX_VALUE))
        db.close()
    }

    @Test fun `version 8 data opens with its visits as they were`() = runBlocking {
        val name = "upgrade.db"
        AppDatabase.open(context, name).apply { visits().allNow(); close() }
        // Put the tables back to how version 8 had them.
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use { old ->
            withoutVersion14(old); withoutVersion13(old); withoutVersion12(old); withoutVersion11(old); withoutVersion10(old)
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
