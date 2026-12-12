package app.lifedata.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [PointEntity::class, CategoryEntity::class, PlaceEntity::class, VisitEntity::class, TripEntity::class, ActivityEntity::class],
    version = 2,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun points(): PointDao
    abstract fun categories(): CategoryDao
    abstract fun places(): PlaceDao
    abstract fun visits(): VisitDao
    abstract fun trips(): TripDao
    abstract fun activities(): ActivityDao

    companion object {
        const val NAME = "lifedata.db"
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2)
                .build()

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE places ADD COLUMN categoryUserSet INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE places ADD COLUMN osmType TEXT")
            }
        }
    }
}
