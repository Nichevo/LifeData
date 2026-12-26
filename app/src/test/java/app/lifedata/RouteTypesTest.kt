package app.lifedata

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lifedata.core.CategoryTree
import app.lifedata.core.TravelMode
import app.lifedata.data.AppDatabase
import app.lifedata.data.PlaceEntity
import app.lifedata.data.PointEntity
import app.lifedata.data.Repository
import app.lifedata.data.routeOffer
import app.lifedata.data.setRouteRule
import app.lifedata.data.setTripModes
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Telling LifeData once how you always travel between two places. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RouteTypesTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private lateinit var processor: DayProcessor
    private val home = 0.0
    private val gym = 6_000 / 111_195.0
    private var homeId = 0L
    private var gymId = 0L
    private fun t(day: Int, h: Int, m: Int = 0) = 1_765_152_000_000L + (day * 24 + h) * 3_600_000L + m * 60_000L

    @Before fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        repo = Repository(db)
        processor = DayProcessor(db, { ZoneOffset.UTC })
        repo.seedIfEmpty()
        homeId = db.places().insert(PlaceEntity(name = "Home", lat = home, lon = 20.0, radiusM = 60.0, categoryId = CategoryTree.HOME_ID))
        gymId = db.places().insert(PlaceEntity(name = "Gym", lat = gym, lon = 20.0, radiusM = 60.0, categoryId = 4))
    }

    @After fun close() = db.close()

    private suspend fun stay(lat: Double, from: Long, to: Long) =
        db.points().insertAll((from..to step 15 * 60_000L).map { PointEntity(timeMs = it, lat = lat, lon = 20.0, accuracyM = 15f, speedMps = 0f) })

    private suspend fun travel(a: Double, b: Double, from: Long, to: Long) = db.points().insertAll((from + 15_000 until to step 15_000L).map {
        PointEntity(timeMs = it, lat = a + (b - a) * (it - from) / (to - from), lon = 20.0, accuracyM = 8f, speedMps = (6_000_000f / (to - from)))
    })

    /** To the gym and back, [minutes] each way. */
    private suspend fun outing(day: Int, minutes: Int = 18) {
        stay(home, t(day, 0), t(day, 6)); travel(home, gym, t(day, 6), t(day, 6, minutes)); stay(gym, t(day, 6, minutes), t(day, 8))
        travel(gym, home, t(day, 8), t(day, 8, minutes)); stay(home, t(day, 8, minutes), t(day, 24) - 60_000)
    }

    private suspend fun detect(days: Int) = processor.processWindow(t(0, 0), t(days, 0))
    private suspend fun trips() = db.trips().allNow()
    private suspend fun modes() = trips().map { it.mode }

    @Test fun `correcting one trip offers the others on that route, both ways`() = runBlocking {
        repeat(3) { outing(it) }; detect(3)
        val was = TravelMode.valueOf(modes().distinct().single())
        assertEquals(6, trips().size)
        val t = trips()[4]
        val to = if (was == TravelMode.CYCLING) TravelMode.DRIVING else TravelMode.CYCLING
        repo.setTripMode(t, to)
        val offer = assertNotNull(repo.routeOffer(t, was, to))
        assertEquals(homeId to gymId, offer.fromId to offer.toId)
        assertEquals(5, offer.earlier.size)
        assertEquals(20.0, offer.fastestKmh, 1.5)
        repo.setTripModes(offer.earlier, to)
        repo.setRouteRule(offer.fromId, offer.toId, to)
        assertEquals(List(6) { to.name }, modes())
        assertNull(repo.routeOffer(t, was, to), "already always that")
        detect(3)
        assertEquals(List(6) { to.name }, modes())
    }

    @Test fun `a rule decides new trips, unless they clearly weren't that`() = runBlocking {
        repo.setRouteRule(gymId, homeId, TravelMode.CYCLING)
        outing(0); outing(1, minutes = 6)
        repeat(2) {
            detect(2)
            assertEquals(listOf("CYCLING", "CYCLING", "DRIVING", "DRIVING"), modes())
            assertEquals(setOf("auto"), trips().map { it.source }.toSet())
        }
        repo.setRouteRule(homeId, gymId, null)
        assertEquals(emptyList(), db.routeRules().allNow())
    }

    @Test fun `a type you set for one trip beats the rule`() = runBlocking {
        repo.setRouteRule(homeId, gymId, TravelMode.CYCLING)
        outing(0); detect(1)
        repo.setTripMode(trips().first(), TravelMode.BUS); detect(1)
        assertEquals(listOf("BUS", "CYCLING"), modes())
    }

    @Test fun `a route made only once or twice isn't worth asking about`() = runBlocking {
        outing(0); detect(1)
        val t = trips().first(); val was = TravelMode.valueOf(t.mode)
        repo.setTripMode(t, TravelMode.BUS)
        assertNull(repo.routeOffer(t, was, TravelMode.BUS))
    }

    @Test fun `merging a place takes its rule along`() = runBlocking {
        val other = db.places().insert(PlaceEntity(name = "Gym door", lat = gym + 0.001, lon = 20.0, radiusM = 60.0, categoryId = 4))
        repo.setRouteRule(homeId, other, TravelMode.CYCLING)
        repo.mergePlaces(db.places().byIdNow(other)!!, db.places().byIdNow(gymId)!!)
        assertEquals(homeId to gymId, db.routeRules().allNow().single().let { it.placeA to it.placeB })
        repo.mergePlaces(db.places().byIdNow(gymId)!!, db.places().byIdNow(homeId)!!)
        assertEquals(emptyList(), db.routeRules().allNow(), "from home to home isn't a route")
    }
}
