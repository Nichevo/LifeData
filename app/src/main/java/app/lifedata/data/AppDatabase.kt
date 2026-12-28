package app.lifedata.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.OutputStream

@Database(
    entities = [PointEntity::class, CategoryEntity::class, PlaceEntity::class, VisitEntity::class, TripEntity::class, ActivityEntity::class, GoalEntity::class, RemovedEntity::class, OutageEntity::class, GpsOnEntity::class, JourneyMarkEntity::class, AwayEditEntity::class, RouteRuleEntity::class, SleepEntity::class, TagEntity::class, DayTagsEntity::class, ChangeEntity::class, HomeWorkEntity::class, TrackedEntity::class],
    version = AppDatabase.VERSION,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun points(): PointDao
    abstract fun categories(): CategoryDao
    abstract fun places(): PlaceDao
    abstract fun visits(): VisitDao
    abstract fun trips(): TripDao
    abstract fun activities(): ActivityDao
    abstract fun goals(): GoalDao
    abstract fun removed(): RemovedDao
    abstract fun outages(): OutageDao
    abstract fun gpsOn(): GpsOnDao
    abstract fun journeyMarks(): JourneyMarkDao
    abstract fun awayEdits(): AwayEditDao
    abstract fun routeRules(): RouteRuleDao
    abstract fun sleeps(): SleepDao
    abstract fun tags(): TagDao
    abstract fun dayTags(): DayTagsDao
    abstract fun changes(): ChangeDao
    abstract fun homeWork(): HomeWorkDao
    abstract fun tracked(): TrackedDao

    companion object {
        const val NAME = "lifedata.db"
        const val VERSION = 18
        fun create(context: Context): AppDatabase {
            app.lifedata.sync.RestoreFiles.applyPending(context.getDatabasePath(NAME))
            return open(context, NAME)
        }

        fun open(context: Context, name: String): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
                .build()

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE places ADD COLUMN categoryUserSet INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE places ADD COLUMN osmType TEXT")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE places ADD COLUMN city TEXT")
                db.execSQL("ALTER TABLE places ADD COLUMN country TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS `goals` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `kind` TEXT NOT NULL, `target` REAL NOT NULL, `categoryId` INTEGER, `mode` TEXT, `atMost` INTEGER NOT NULL)")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE visits ADD COLUMN note TEXT")
            }
        }
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE points ADD COLUMN altitudeM REAL")
                db.execSQL("ALTER TABLE points ADD COLUMN demM REAL")
            }
        }
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE places ADD COLUMN area TEXT")
            }
        }
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE trips ADD COLUMN externalId TEXT")
                db.execSQL("ALTER TABLE trips ADD COLUMN revision TEXT")
                db.execSQL("ALTER TABLE trips ADD COLUMN title TEXT")
                db.execSQL("ALTER TABLE trips ADD COLUMN extJson TEXT")
            }
        }
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE places ADD COLUMN zones TEXT")
            }
        }
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE visits ADD COLUMN fixed INTEGER NOT NULL DEFAULT 0")
                // Visits edited before now keep exactly the times they have.
                db.execSQL("UPDATE visits SET fixed = 3 WHERE locked = 1 OR source != 'auto'")
                db.execSQL("CREATE TABLE IF NOT EXISTS `removed` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `startMs` INTEGER NOT NULL, `endMs` INTEGER NOT NULL, `fixed` INTEGER NOT NULL, `externalId` TEXT)")
            }
        }
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE places ADD COLUMN zone TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS `outages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `startMs` INTEGER NOT NULL, `endMs` INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_outages_startMs` ON `outages` (`startMs`)")
            }
        }
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE places ADD COLUMN nameOk INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE trips ADD COLUMN pauses TEXT")
            }
        }
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `gps_on` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `startMs` INTEGER NOT NULL, `endMs` INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_gps_on_startMs` ON `gps_on` (`startMs`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `journey_marks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `startMs` INTEGER NOT NULL, `endMs` INTEGER NOT NULL, `together` INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `away_edits` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `startMs` INTEGER NOT NULL, `endMs` INTEGER NOT NULL, `name` TEXT, `hidden` INTEGER NOT NULL, `dates` INTEGER NOT NULL)")
            }
        }
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE categories ADD COLUMN autoName TEXT")
                db.execSQL("ALTER TABLE categories ADD COLUMN gone INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE outages ADD COLUMN paused INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE TABLE IF NOT EXISTS `route_rules` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `placeA` INTEGER NOT NULL, `placeB` INTEGER NOT NULL, `mode` TEXT NOT NULL)")
            }
        }
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `sleeps` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `startMs` INTEGER NOT NULL, `endMs` INTEGER NOT NULL, `wokeMs` INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sleeps_wokeMs` ON `sleeps` (`wokeMs`)")
            }
        }
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (table in listOf("visits", "trips", "away_edits")) db.execSQL("ALTER TABLE $table ADD COLUMN tags TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS `tags` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `kind` TEXT NOT NULL, `colorArgb` INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `day_tags` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `day` INTEGER NOT NULL, `tags` TEXT NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `changes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `atMs` INTEGER NOT NULL, `what` TEXT NOT NULL, `data` BLOB NOT NULL, `undoneMs` INTEGER)")
            }
        }
        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `home_work` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `day` INTEGER NOT NULL, `worked` INTEGER NOT NULL, `startMin` INTEGER NOT NULL, `endMin` INTEGER NOT NULL, `atMs` INTEGER NOT NULL)")
            }
        }
        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `tracked` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `externalId` TEXT NOT NULL, `startMs` INTEGER NOT NULL, `endMs` INTEGER NOT NULL, `activity` TEXT NOT NULL, `work` INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tracked_startMs` ON `tracked` (`startMs`)")
            }
        }
        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `tracked` ADD COLUMN `tags` TEXT")
                db.execSQL("ALTER TABLE `tracked` ADD COLUMN `note` TEXT")
                db.execSQL("ALTER TABLE `tracked` ADD COLUMN `colorArgb` INTEGER")
            }
        }
        // Undo puts whole rows from up to 30 days back into these tables, so a column added here needs a default.
    }
}

/** Copies the whole database [to] one file. Nothing can be written while it's read, so the copy is never half of a change. */
suspend fun AppDatabase.copyTo(context: Context, to: OutputStream): Long {
    // Fold the write-ahead log into the main file first, so one file is a complete copy.
    openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() }
    return withTransaction { context.getDatabasePath(AppDatabase.NAME).inputStream().use { it.copyTo(to) } }
}
