package app.lifedata

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lifedata.core.DayFeed
import app.lifedata.core.LocalDays
import app.lifedata.data.AppDatabase
import app.lifedata.data.PlaceEntity
import app.lifedata.data.Repository
import app.lifedata.data.TripEntity
import app.lifedata.data.VisitEntity
import app.lifedata.data.dayFeed
import app.lifedata.data.recordedDays
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FeedTest {
    @Test fun `the day's file has everything but the names of private places`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        val repo = Repository(db); repo.seedIfEmpty()
        val days = LocalDays(ZoneOffset.UTC); val date = LocalDate.of(2025, 12, 8)
        fun t(h: Int) = days.startOf(date) + h * 3_600_000L
        db.places().insert(PlaceEntity(1, "Home", 0.0, 20.0, 60.0, 1)); db.places().insert(PlaceEntity(2, "Secret spot", 1.0, 20.0, 60.0, 3, isPrivate = true)); db.places().insert(PlaceEntity(3, "Corner shop", 1.0, 21.0, 60.0, 8))
        db.visits().insertAll(listOf(VisitEntity(startMs = t(-4), endMs = t(8), placeId = 1), VisitEntity(startMs = t(9), endMs = t(11), placeId = 2), VisitEntity(startMs = t(11), endMs = t(12), placeId = 3)))
        db.trips().insertAll(listOf(TripEntity(startMs = t(8), endMs = t(9), distanceM = 42_000.0, mode = "DRIVING")))
        val f = repo.dayFeed(date, days, DayFeed.Part.entries.toSet())!!
        assertContains(f, """"minutes": {"Home":480,"Private":120,"Shopping":60,"Travel":60}""")
        assertContains(f, """{"place":"Corner shop","group":"Shopping > Supermarkets","from":"11:00","to":"12:00"}""")
        assertContains(f, """{"mode":"driving","from":"08:00","to":"09:00","km":42.0}""")
        assertFalse("Secret" in f || "Social" in f)
        assertNull(repo.dayFeed(date.plusDays(3), days, DayFeed.Part.entries.toSet()))
        db.close()
    }

    @Test fun `older days are the finished ones with something recorded, newest first`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        val repo = Repository(db); repo.seedIfEmpty()
        val days = LocalDays(ZoneOffset.UTC); val first = LocalDate.of(2019, 3, 1); val today = LocalDate.of(2025, 12, 8)
        fun t(d: LocalDate, h: Int) = days.startOf(d) + h * 3_600_000L
        db.places().insert(PlaceEntity(1, "Home", 0.0, 20.0, 60.0, 1))
        // Two nights, ending exactly at midnight, then nothing for years, then a trip that runs into today.
        db.visits().insertAll(listOf(VisitEntity(startMs = t(first, 20), endMs = t(first, 72), placeId = 1), VisitEntity(startMs = t(today, 1), endMs = t(today, 2), placeId = 1)))
        db.trips().insertAll(listOf(TripEntity(startMs = t(today, -1), endMs = t(today, 1), distanceM = 9_000.0, mode = "DRIVING")))
        val found = repo.recordedDays(days, today)
        assertEquals(listOf(today.minusDays(1), first.plusDays(2), first.plusDays(1), first), found)
        found.forEach { assertNotNull(repo.dayFeed(it, days, DayFeed.Part.entries.toSet())) }
        assertNull(repo.dayFeed(first.plusDays(3), days, DayFeed.Part.entries.toSet()))
        db.close()
    }
}
