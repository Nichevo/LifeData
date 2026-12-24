package app.lifedata

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lifedata.core.LocalDays
import app.lifedata.data.AppDatabase
import app.lifedata.data.GpsOnEntity
import app.lifedata.data.OutageEntity
import app.lifedata.data.PlaceEntity
import app.lifedata.data.PointEntity
import app.lifedata.data.Repository
import app.lifedata.data.VisitEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RecordingHealthTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private val days = LocalDays(ZoneOffset.UTC)
    private val first = LocalDate.of(2025, 12, 8)
    private fun t(day: Int, h: Int, m: Int = 0) = days.startOf(first.plusDays(day.toLong())) + h * 3_600_000L + m * 60_000L

    @Before fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        repo = Repository(db)
        db.places().insert(PlaceEntity(1, "Home", 0.0, 20.0, 60.0, categoryId = null)); Unit
    }
    @After fun close() = db.close()

    private suspend fun home(from: Long, to: Long) = db.visits().insertAll(listOf(VisitEntity(startMs = from, endMs = to, placeId = 1)))

    @Test fun `a day the recorder was off is the worst one, and says why`() = runBlocking {
        home(t(0, 6), t(1, 0)); home(t(2, 0), t(2, 12))
        db.outages().insert(OutageEntity(startMs = t(1, 0), endMs = t(2, 0)))
        val h = assertNotNull(repo.health(days, stopped = false, gpsSince = null, now = t(2, 12)))
        assertEquals(3, h.days.size, "days before anything was recorded don't count against it")
        assertEquals(first.plusDays(1), h.worst?.date)
        assertEquals(24 * 3_600_000L, h.missedMs)
        assertEquals(0.0, h.worst!!.fraction)
        assertTrue(h.worstWasOff)
        assertEquals(1 - 24.0 / (18 + 24 + 12), h.fraction, 1e-6)
    }

    @Test fun `time you've deleted yourself wasn't missed`() = runBlocking {
        home(t(0, 0), t(3, 0))
        repo.deleteDay(t(1, 0), t(2, 0))
        val h = assertNotNull(repo.health(days, stopped = false, gpsSince = null, now = t(3, 0) - 1))
        assertNull(h.worst); assertEquals(1.0, h.fraction)
    }

    @Test fun `a gap with the recorder running isn't blamed on it`() = runBlocking {
        home(t(0, 0), t(0, 10)); home(t(0, 14), t(1, 0))
        val h = assertNotNull(repo.health(days, stopped = false, gpsSince = null, now = t(1, 0) - 1))
        assertEquals(4 * 3_600_000L, h.worst?.missedMs); assertFalse(h.worstWasOff)
    }

    @Test fun `GPS time is what was noted, with what's running now, and from the fixes before that`() = runBlocking {
        home(t(0, 0), t(3, 0))
        // Half an hour of fixes, from before GPS time was noted.
        db.points().insertAll((0..30).map { PointEntity(timeMs = t(0, 9, it), lat = 0.0, lon = 20.0, accuracyM = 5f, speedMps = null, altitudeM = null, source = "phone") })
        db.gpsOn().insert(GpsOnEntity(startMs = t(1, 10), endMs = t(1, 11)))
        val h = assertNotNull(repo.health(days, stopped = false, gpsSince = t(2, 11), now = t(2, 12)))
        assertEquals(listOf(30L, 60L, 60L), h.gpsMs.map { it / 60_000 })
        assertEquals(t(1, 10), h.gpsEstimatedUntil)
        assertNull(repo.health(days, stopped = false, gpsSince = null, count = 2, now = t(2, 12))!!.gpsEstimatedUntil, "every day shown was noted")
    }
}
