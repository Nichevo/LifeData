package app.lifedata

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lifedata.core.CategoryTree
import app.lifedata.core.Journey
import app.lifedata.core.LocalDays
import app.lifedata.core.Span
import app.lifedata.core.TravelMode
import app.lifedata.core.TripAway
import app.lifedata.core.TripsAway
import app.lifedata.data.ActivityEntity
import app.lifedata.data.AppDatabase
import app.lifedata.data.Derived
import app.lifedata.data.Derived.toCore
import app.lifedata.data.PlaceEntity
import app.lifedata.data.PointEntity
import app.lifedata.data.Repository
import app.lifedata.data.TimeSpent
import app.lifedata.data.TripEntity
import app.lifedata.data.VisitEntity
import app.lifedata.processing.DayProcessor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Journeys and trips away as they come out of what's saved, and what you say about them sticking. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class JourneysKeptTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private lateinit var processor: DayProcessor

    private val metre = 1 / 111_195.0
    private val home = 0.0 to 20.0
    private val car = 320 * metre to 20.0
    private val park = car.first + 14_000 * metre to 20.0
    private val work = park.first + 750 * metre to 20.0
    private var homeId = 0L
    private var workId = 0L
    private val midnight = 1_765_152_000_000L
    private fun t(h: Int, m: Int = 0, s: Int = 0) = midnight + h * 3_600_000L + m * 60_000L + s * 1_000L

    @Before fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        repo = Repository(db)
        processor = DayProcessor(db, { ZoneOffset.UTC })
        repo.seedIfEmpty()
        homeId = db.places().insert(PlaceEntity(name = "Home", lat = home.first, lon = home.second, radiusM = 60.0, categoryId = CategoryTree.HOME_ID))
        workId = db.places().insert(PlaceEntity(name = "Work", lat = work.first, lon = work.second, radiusM = 60.0, categoryId = 2))
    }

    @After fun close() = db.close()

    private suspend fun stay(at: Pair<Double, Double>, from: Long, to: Long, every: Long = 15 * 60_000L) =
        db.points().insertAll((from..to step every).map { PointEntity(timeMs = it, lat = at.first, lon = at.second, accuracyM = 15f, speedMps = 0f) })

    private suspend fun travel(a: Pair<Double, Double>, b: Pair<Double, Double>, from: Long, to: Long, speed: Float) =
        db.points().insertAll((from + 15_000 until to step 15_000L).map { x ->
            val k = (x - from).toDouble() / (to - from)
            PointEntity(timeMs = x, lat = a.first + (b.first - a.first) * k, lon = 20.0, accuracyM = 8f, speedMps = speed)
        })

    private suspend fun noticed(at: Long, what: String) = db.activities().insert(ActivityEntity(timeMs = at, type = what, entering = true))

    /** Walk 4 minutes to the car, drive 17, walk 10. */
    private suspend fun commute() {
        stay(home, t(0), t(8)); travel(home, car, t(8), t(8, 4), 1.3f); travel(car, park, t(8, 4), t(8, 21), 13.7f)
        travel(park, work, t(8, 21), t(8, 31), 1.25f); stay(work, t(8, 31), t(12))
        noticed(t(8, 1), "WALKING"); noticed(t(8, 5), "IN_VEHICLE"); noticed(t(8, 22), "WALKING"); noticed(t(8, 31), "STILL")
    }

    private suspend fun trips() = db.trips().allNow()
    private suspend fun journeys(): List<Journey> = Derived.journeys(db.visits().allNow(), trips(), db.places().allNow(), db.journeyMarks().allNow())
    private fun near(expected: Long, actual: Long) = assertTrue(abs(expected - actual) <= 90_000L, "${(actual - expected) / 60_000.0} min out")

    @Test fun `a walk to the car, the drive and the walk in are one journey of three trips`() = runBlocking {
        commute()
        repeat(2) {
            processor.processWindow(t(0), t(12))
            assertEquals(listOf("WALKING", "DRIVING", "WALKING"), trips().map { it.mode })
            assertEquals(15_070.0, trips().sumOf { it.distanceM }, 200.0)
            val j = journeys().single()
            assertEquals(homeId to workId, j.fromId to j.toId)
            near(t(8), j.span.startMs); near(t(8, 31), j.span.endMs)
            near(t(8, 4), j.legs[0].span.endMs); near(t(8, 21), j.legs[1].span.endMs)
            assertEquals(0L, j.waitingMs)
        }
    }

    @Test fun `correcting the drive while on it leaves the walks alone`() = runBlocking {
        stay(home, t(0), t(8)); travel(home, car, t(8), t(8, 4), 1.3f); noticed(t(8, 1), "WALKING"); noticed(t(8, 5), "IN_VEHICLE")
        val half = (car.first + park.first) / 2 to 20.0
        travel(car, half, t(8, 4), t(8, 12, 30), 13.7f)
        processor.processWindow(t(0), t(8, 12, 30))
        repo.setTripMode(trips().last(), TravelMode.BUS)
        travel(half, park, t(8, 12, 30), t(8, 21), 13.7f); travel(park, work, t(8, 21), t(8, 31), 1.25f); stay(work, t(8, 31), t(12)); noticed(t(8, 22), "WALKING")
        processor.processWindow(t(0), t(12))
        assertEquals(listOf("WALKING", "BUS", "WALKING"), trips().map { it.mode })
        near(t(8, 21), trips()[1].endMs)
        assertEquals(14_000.0, trips()[1].distanceM, 300.0)
        assertEquals(1, journeys().size)
    }

    @Test fun `trips from before are cut into legs once, except those you corrected`() = runBlocking {
        commute()
        val old = TripEntity(startMs = t(8), endMs = t(8, 31), distanceM = 15_000.0, mode = "DRIVING")
        db.trips().insertAll(listOf(old, old.copy(startMs = t(8, 1), endMs = t(8, 30), source = "manual")))
        repo.cutIntoLegs()
        val once = trips()
        assertEquals(listOf("WALKING", "DRIVING", "DRIVING", "WALKING"), once.map { it.mode })
        assertEquals(15_000.0, once.filter { it.source == "auto" }.sumOf { it.distanceM }, 1.0)
        assertEquals(1, once.count { it.source == "manual" })
        repo.cutIntoLegs()
        assertEquals(once, trips())
    }

    /** Walk, six minutes at a stop, then a bus. */
    private suspend fun byBus(): Long {
        val stop = car
        db.places().insert(PlaceEntity(name = "Example Station", lat = stop.first, lon = stop.second, radiusM = 60.0, categoryId = CategoryTree.OTHER_ID))
        stay(home, t(0), t(8)); travel(home, stop, t(8), t(8, 4), 1.3f); stay(stop, t(8, 4), t(8, 11), 60_000L)
        travel(stop, work, t(8, 11), t(8, 30), 13f); stay(work, t(8, 30), t(12))
        noticed(t(8, 1), "WALKING"); noticed(t(8, 12), "IN_VEHICLE")
        processor.processWindow(t(0), t(12))
        return db.visits().allNow()[1].id
    }

    @Test fun `waiting for a bus is part of the journey until you say it was a real stop`() = runBlocking {
        val stopId = byBus()
        val j = journeys().single()
        assertEquals(listOf(stopId), j.waits.map { it.visitId })
        near(j.span.startMs + 6 * 60_000L, j.span.startMs + j.waitingMs)
        val between = Span(j.legs[0].span.endMs, j.legs[1].span.startMs)
        repo.markJourney(between, together = false)
        processor.processWindow(t(0), t(12))
        assertEquals(2, journeys().size)
        repo.markJourney(between, together = true)
        assertEquals(1, journeys().size)
        assertEquals(1, db.journeyMarks().allNow().size, "the last thing you said is what counts")
        repo.deleteDay(t(0), t(24))
        assertEquals(0, db.journeyMarks().allNow().size)
    }

    @Test fun `a note at the stop makes it a real one`() = runBlocking {
        byBus()
        repo.setNote(db.visits().allNow()[1], "Met Sam")
        assertEquals(2, journeys().size)
    }

    private suspend fun away(): List<TripAway> {
        val places = db.places().allNow()
        return TripsAway(TimeSpent.entries(db.visits().allNow(), trips(), places), Derived.awayPlaces(places, repo.tree.first()), LocalDays(ZoneOffset.UTC), t(24 * 30), 50_000.0)
            .trips(db.awayEdits().all().first().map { it.toCore() })
    }

    @Test fun `a trip away keeps its name through being put aside, brought back and given new dates`() = runBlocking {
        val lake = db.places().insert(PlaceEntity(name = "Motel", lat = 1.0, lon = 20.0, radiusM = 60.0, categoryId = CategoryTree.OTHER_ID, city = "Lakeside"))
        db.visits().insertAll((0 until 20).map { d -> VisitEntity(startMs = t(d * 24 + 18), endMs = t(d * 24 + 32), placeId = if (d in 8..10) lake else homeId) })
        val trip = away().single()
        assertEquals("Lakeside" to 3, trip.name to trip.nights)
        repo.renameAway(trip, "Fishing")
        repo.hideAway(away().single())
        assertEquals(emptyList(), away())
        repo.bringBackAway(db.awayEdits().all().first().filter { it.hidden }.map { it.id })
        assertEquals("Fishing", away().single().name)
        repo.setAwayDates(away().single(), Span(t(7 * 24 + 9), t(12 * 24 + 9)))
        assertEquals("Fishing" to 5, away().single().let { it.name to it.nights })
        assertEquals(1, db.awayEdits().all().first().size)
        repo.renameAway(away().single(), " ")
        assertEquals("Lakeside", away().single().name)
    }
}
