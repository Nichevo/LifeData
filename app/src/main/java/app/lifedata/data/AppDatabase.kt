package app.lifedata.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [PointEntity::class, CategoryEntity::class, PlaceEntity::class, VisitEntity::class, TripEntity::class, ActivityEntity::class],
    version = 1,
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
            Room.databaseBuilder(context, AppDatabase::class.java, NAME).build()
    }
}
