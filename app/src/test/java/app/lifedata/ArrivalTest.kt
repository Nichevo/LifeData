package app.lifedata

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lifedata.core.CategoryTree
import app.lifedata.data.AppDatabase
import app.lifedata.data.PlaceEntity
import app.lifedata.data.PointEntity
import app.lifedata.data.Repository
import app.lifedata.processing.DayProcessor
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneOffset
import kotlin.test.assertEquals

/** Which place you're put at when you come in from a walk and the phone only has a rough idea where it is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ArrivalTest {
    private lateinit var db: AppDatabase
    private lateinit var processor: DayProcessor
    private val metre = 1 / 111_195.0
    private var homeId = 0L
    private fun t(m: Int) = 1_765_152_000_000L + m * 60_000L

    @Before fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        processor = DayProcessor(db, { ZoneOffset.UTC })
        Repository(db).seedIfEmpty()
        homeId = db.places().insert(PlaceEntity(name = "Home", lat = 0.0, lon = 20.0, radiusM = 60.0, categoryId = CategoryTree.HOME_ID))
    }

    @After fun close() = db.close()

    private suspend fun fix(at: Long, metres: Double, accuracyM: Float) =
        db.points().insertAll(listOf(PointEntity(timeMs = at, lat = metres * metre, lon = 20.0, accuracyM = accuracyM, speedMps = null)))

    /** A 10 minute walk that ends [doorM] from Home, then only rough fixes [roughM] from Home. */
    private suspend fun walkThenRough(doorM: Double, roughM: Double) {
        for (q in 0..40) fix(t(0) + q * 15_000L, 800 + (doorM - 800) * q / 40, 8f)
        listOf(12, 25, 39).forEach { fix(t(it), roughM, 120f) }
        processor.processWindow(t(0), t(40))
    }

    @Test fun `coming home to rough fixes is coming home`() = runBlocking {
        walkThenRough(doorM = 25.0, roughM = 135.0)
        assertEquals(listOf(homeId), db.visits().allNow().map { it.placeId })
        assertEquals(1, db.places().allNow().size)
    }

    @Test fun `a wrong place made earlier doesn't draw you back`() = runBlocking {
        db.places().insert(PlaceEntity(name = "Down the street", lat = 135 * metre, lon = 20.0, radiusM = 40.0, categoryId = CategoryTree.OTHER_ID))
        walkThenRough(doorM = 25.0, roughM = 135.0)
        assertEquals(listOf(homeId), db.visits().allNow().map { it.placeId })
    }

    @Test fun `a neighbour you walked to isn't Home`() = runBlocking {
        walkThenRough(doorM = 135.0, roughM = 150.0)
        assertEquals(0, db.visits().allNow().count { it.placeId == homeId })
        assertEquals(2, db.places().allNow().size)
    }
}
