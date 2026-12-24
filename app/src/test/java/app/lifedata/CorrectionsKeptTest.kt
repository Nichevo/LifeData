package app.lifedata

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lifedata.core.Area
import app.lifedata.core.CategoryTree
import app.lifedata.core.Pauses
import app.lifedata.core.TravelMode
import app.lifedata.data.ActivityEntity
import app.lifedata.data.AppDatabase
import app.lifedata.data.PlaceEntity
import app.lifedata.data.PointEntity
import app.lifedata.data.Repository
import app.lifedata.data.TimeSpent
import app.lifedata.data.TripEntity
import app.lifedata.data.VisitEntity
import app.lifedata.data.nearPrivatePlaces
import app.lifedata.processing.DayProcessor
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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What you correct has to survive detection running again, and detection has to work around it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CorrectionsKeptTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private lateinit var processor: DayProcessor

    private val metre = 1 / 111_195.0
    private val home = 0.0 to 20.0
    private val work = 0.036 to 20.0 // 4 km away
    private var homeId = 0L
    private var workId = 0L

    /** Midnight of the day being tested. Tests that end "now" move it so that their last hour is now. */
    private var midnight = 1_765_152_000_000L
    private fun t(h: Int, m: Int = 0) = midnight + h * 3_600_000L + m * 60_000L
    private fun nowIs(h: Int, m: Int = 0) { midnight = System.currentTimeMillis() - h * 3_600_000L - m * 60_000L }

    @Before fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        repo = Repository(db)
        processor = DayProcessor(db, { ZoneOffset.UTC })
        repo.seedIfEmpty()
        homeId = db.places().insert(PlaceEntity(name = "Home", lat = home.first, lon = home.second, radiusM = 60.0, categoryId = CategoryTree.HOME_ID))
        workId = db.places().insert(PlaceEntity(name = "Work", lat = work.first, lon = work.second, radiusM = 60.0, categoryId = 2))
    }

    @After fun close() = db.close()

    private fun fix(at: Long, lat: Double, lon: Double, accuracy: Float = 15f, speed: Float? = 0f) = PointEntity(timeMs = at, lat = lat, lon = lon, accuracyM = accuracy, speedMps = speed)

    private suspend fun stay(at: Pair<Double, Double>, from: Long, to: Long) =
        db.points().insertAll((from..to step 15 * 60_000L).mapIndexed { i, x -> fix(x, at.first + (i % 3 - 1) * 5 * metre, at.second) })

    private suspend fun travel(a: Pair<Double, Double>, b: Pair<Double, Double>, from: Long, to: Long, speed: Float = 14f) =
        db.points().insertAll((from + 15_000 until to step 15_000L).map { x ->
            val k = (x - from).toDouble() / (to - from)
            fix(x, a.first + (b.first - a.first) * k, a.second + (b.second - a.second) * k, 8f, speed)
        })

    /** Home overnight, work from 8:47 to 17:00, home again until 7:00. Stops at [until]. */
    private suspend fun ordinaryDay(until: Long) {
        stay(home, t(-6), t(8, 30)); travel(home, work, t(8, 30), t(8, 47)); stay(work, t(8, 47), minOf(until, t(17)))
        if (until > t(17)) { travel(work, home, t(17), t(17, 17)); stay(home, t(17, 17), until) }
    }

    private suspend fun visits() = db.visits().allNow()
    private suspend fun trips() = db.trips().allNow()
    private fun near(expected: Long, actual: Long, slackMin: Int = 16) = assertTrue(abs(expected - actual) <= slackMin * 60_000L, "expected about $expected, was $actual")

    /** Visits never overlap each other, whatever was done to them. */
    private suspend fun assertNoOverlap() = visits().zipWithNext().forEach { (a, b) -> assertTrue(a.endMs <= b.startMs, "$a overlaps $b") }

    @Test fun `a visit added inside a longer one leaves the rest of it`() = runBlocking {
        nowIs(17)
        ordinaryDay(t(17)); processor.processWindow(t(0), t(17))
        val cafe = repo.addPlace("Cafe", work.first + 300 * metre, work.second, 3)
        repo.addManualVisit(cafe, t(12), t(12, 30))
        repeat(2) {
            assertEquals(listOf(homeId, workId, cafe, workId), visits().map { it.placeId })
            assertEquals(t(12), visits()[1].endMs)
            assertEquals(t(12, 30), visits()[3].startMs)
            assertNoOverlap()
            processor.processWindow(t(16), t(17))
        }
        // Taking it out again gives the whole day back.
        repo.deleteVisit(visits()[2]); processor.processWindow(t(16), t(17))
        assertEquals(listOf(homeId, workId), visits().map { it.placeId })
        near(t(17), visits().last().endMs)
    }

    @Test fun `a note stays, and the visit keeps counting`() = runBlocking {
        nowIs(12)
        ordinaryDay(t(11)); processor.processWindow(t(0), t(11))
        repo.setNote(visits().last(), " Planning day ")
        stay(work, t(11, 15), t(12)); processor.processWindow(t(11), t(12))
        assertEquals("Planning day", visits().last().note)
        near(t(12), visits().last().endMs)
        assertEquals(2, visits().size)
    }

    @Test fun `reclassifying the visit you're in doesn't end it`() = runBlocking {
        nowIs(17)
        ordinaryDay(t(11)); processor.processWindow(t(0), t(11))
        // The copy on screen is drawn up to now; that must not be saved as its end.
        repo.reclassifyVisit(visits().last().copy(endMs = t(11, 20)), 3)
        stay(work, t(11, 15), t(17)); processor.processWindow(t(11), t(17))
        val v = visits().last()
        assertEquals(3, v.categoryOverrideId)
        assertEquals(t(8, 47), v.startMs)
        near(t(17), v.endMs)
        assertEquals(2, visits().size)
    }

    @Test fun `fixing when you arrived leaves the end open, and the part cut off stays off`() = runBlocking {
        nowIs(17)
        ordinaryDay(t(11)); processor.processWindow(t(0), t(11))
        val v = visits().last()
        repo.setVisitTimes(v.copy(endMs = t(11, 10)), t(9, 30), t(11, 10))
        stay(work, t(11, 15), t(17)); processor.processWindow(t(11), t(17))
        assertEquals(2, visits().size)
        assertEquals(t(9, 30), visits().last().startMs)
        near(t(17), visits().last().endMs)
    }

    @Test fun `ending the visit you're in early sticks`() = runBlocking {
        nowIs(17)
        ordinaryDay(t(13)); processor.processWindow(t(0), t(13))
        repo.setVisitTimes(visits().last(), visits().last().startMs, t(12))
        stay(work, t(13, 15), t(17)); processor.processWindow(t(13), t(17))
        assertEquals(2, visits().size)
        assertEquals(t(12), visits().last().endMs)
    }

    @Test fun `both halves of a split stay, and the second keeps counting`() = runBlocking {
        nowIs(17)
        ordinaryDay(t(13)); processor.processWindow(t(0), t(13))
        repo.splitVisit(visits().last().copy(endMs = t(13, 10)), t(11))
        repo.reclassifyVisit(visits().last(), 4)
        stay(work, t(13, 15), t(17)); processor.processWindow(t(13), t(17))
        val (a, b) = visits().takeLast(2)
        assertEquals(t(11), a.endMs); assertEquals(t(11), b.startMs)
        assertEquals(null, a.categoryOverrideId); assertEquals(4, b.categoryOverrideId)
        near(t(17), b.endMs)
        assertEquals(3, visits().size)
    }

    @Test fun `a correction finds its visit after detection has replaced the row`() = runBlocking {
        nowIs(17)
        ordinaryDay(t(16)); processor.processWindow(t(0), t(16))
        val onScreen = visits().last()
        stay(work, t(16, 15), t(17)); processor.processWindow(t(16), t(17))
        assertFalse(visits().any { it.id == onScreen.id })
        repo.setNote(onScreen, "Still here")
        assertEquals("Still here", visits().last().note)
        near(t(17), visits().last().endMs)
    }

    @Test fun `a deleted visit stays deleted until you ask for it back`() = runBlocking {
        nowIs(17)
        ordinaryDay(t(13)); processor.processWindow(t(0), t(13))
        repo.deleteVisit(visits().last())
        stay(work, t(13, 15), t(17)); processor.processWindow(t(13), t(17))
        assertEquals(listOf(homeId), visits().map { it.placeId })
        processor.recheck(t(0), t(17))
        assertEquals(listOf(homeId, workId), visits().map { it.placeId })
    }

    @Test fun `deleting a short visit never takes the stay around it`() = runBlocking {
        stay(home, t(0), t(12))
        db.visits().insertAll(listOf(VisitEntity(startMs = t(5), endMs = t(5, 10), placeId = workId)))
        repo.deleteVisit(visits().single())
        processor.processWindow(t(0), t(12))
        assertEquals(listOf(t(0) to t(5), t(5, 10) to t(12)), visits().map { it.startMs to it.endMs })
    }

    @Test fun `undoing a trip leaves the following night whole`() = runBlocking {
        ordinaryDay(t(31)); processor.processWindow(t(0), t(31))
        val before = visits().map { Triple(it.startMs, it.endMs, it.placeId) }
        repo.setTripMode(trips().last(), TravelMode.BUS)
        assertTrue(processor.undoTrip(trips().last()))
        assertEquals("DRIVING", trips().last().mode)
        assertEquals("auto", trips().last().source)
        assertEquals(before, visits().map { Triple(it.startMs, it.endMs, it.placeId) })
        assertEquals(2, trips().size)
    }

    @Test fun `undoing a trip whose points are gone keeps the trip`() = runBlocking {
        ordinaryDay(t(31)); processor.processWindow(t(0), t(31))
        repo.setTripMode(trips().last(), TravelMode.BUS)
        db.points().deleteBetween(0, Long.MAX_VALUE)
        assertFalse(processor.undoTrip(trips().last()))
        assertEquals("BUS", trips().last().mode)
    }

    @Test fun `trips aren't joined across a day at work`() = runBlocking {
        ordinaryDay(t(31)); processor.processWindow(t(0), t(31))
        val (a, b) = trips()
        repo.joinTrips(a, b)
        assertEquals(2, trips().size)
        assertEquals(3, visits().size)
    }

    @Test fun `a drive that ends on foot is a drive`() = runBlocking {
        stay(home, t(6), t(8, 30)); travel(home, work, t(8, 30), t(8, 47)); stay(work, t(8, 47), t(12))
        db.activities().insert(ActivityEntity(timeMs = t(8, 31), type = "IN_VEHICLE", entering = true))
        db.activities().insert(ActivityEntity(timeMs = t(8, 46), type = "WALKING", entering = true))
        processor.processWindow(t(6), t(12))
        assertEquals("DRIVING", trips().single().mode)
    }

    private fun box(centre: Pair<Double, Double>, r: Double) = (r * metre).let { d ->
        listOf(centre.first + d to centre.second - d, centre.first + d to centre.second + d, centre.first - d to centre.second + d, centre.first - d to centre.second - d)
    }

    /** Morning at work, a 36 minute loop reaching [far] metres away, then the afternoon. */
    private suspend fun lunchLoop(far: Double) {
        stay(work, t(9), t(12))
        val d = far * metre
        val corners = listOf(work, work.first + d to work.second, work.first + d to work.second + d, work.first to work.second + d, work)
        corners.zipWithNext().forEachIndexed { i, (a, b) -> travel(a, b, t(12, i * 9), t(12, i * 9 + 9), 1.3f) }
        stay(work, t(12, 36), t(17))
    }

    @Test fun `a walk out of a bordered site is a trip, one inside it isn't`() = runBlocking {
        db.places().update(db.places().byIdNow(workId)!!.copy(area = Area.encode(box(work, 400.0))))
        lunchLoop(700.0); processor.processWindow(t(9), t(17))
        assertEquals(2, visits().size)
        assertEquals("WALKING", trips().single().mode)

        db.places().update(db.places().byIdNow(workId)!!.copy(area = Area.encode(box(work, 900.0))))
        processor.processWindow(t(9), t(17))
        assertEquals(1, visits().size)
        assertEquals(0, trips().size)
    }

    @Test fun `drawing a border keeps walks that leave it`() = runBlocking {
        lunchLoop(700.0); processor.processWindow(t(9), t(17))
        repo.setPlaceArea(db.places().byIdNow(workId)!!, box(work, 400.0))
        assertEquals(1, trips().size)
        repo.setPlaceArea(db.places().byIdNow(workId)!!, box(work, 900.0))
        assertEquals(0, trips().size)
        assertEquals(1, visits().size)
    }

    private val google = """{"semanticSegments":[
        {"startTime":"2025-12-01T09:00:00Z","endTime":"2025-12-01T17:00:00Z","visit":{"topCandidate":{"placeId":"x","placeLocation":{"latLng":"0.036°, 20.0°"}}}},
        {"startTime":"2025-12-01T17:00:00Z","endTime":"2025-12-01T17:30:00Z","activity":{"distanceMeters":4000,"topCandidate":{"type":"IN_PASSENGER_VEHICLE"}}}]}"""

    @Test fun `importing the same file twice changes nothing`() = runBlocking {
        processor.importGoogle(google)
        val v = visits(); val tr = trips()
        assertEquals(1, v.size); assertEquals(1, tr.size)
        val said = processor.importGoogle(google)
        assertEquals(v, visits()); assertEquals(tr, trips())
        assertTrue("2 were already recorded" in said, said)
    }

    @Test fun `an import only fills in what the phone missed`() = runBlocking {
        val nine = 1_764_579_600_000L // 2025-12-01 09:00 UTC
        db.visits().insertAll(listOf(VisitEntity(startMs = nine + 3_600_000, endMs = nine + 7_200_000, placeId = homeId)))
        processor.importGoogle(google)
        assertEquals(listOf(workId, homeId, workId), visits().map { it.placeId })
        assertNoOverlap()
    }

    @Test fun `nothing inside a private place's border is exported`() = runBlocking {
        db.places().update(db.places().byIdNow(workId)!!.copy(area = Area.encode(box(work, 300.0))))
        repo.setPlacePrivate(db.places().byIdNow(workId)!!, true)
        db.points().insertAll(listOf(250, 340, 500).map { fix(t(10), work.first + it * metre, work.second) })
        assertEquals(1, repo.exportPoints().size)
    }

    @Test fun `a deleted day isn't bridged over, and its car trip isn't imported again`() = runBlocking {
        stay(home, t(-6), t(30)); processor.processWindow(t(0), t(30))
        db.trips().insertAll(listOf(TripEntity(startMs = t(10), endMs = t(11), distanceM = 9_000.0, mode = "DRIVING", source = TripEntity.MILEAGE, externalId = "car-1")))
        repo.deleteDay(t(0), t(24))
        repeat(2) {
            assertEquals(listOf(t(-6) to t(0), t(24) to t(30)), visits().map { it.startMs to it.endMs })
            processor.processWindow(t(24), t(30))
        }
        assertEquals(listOf("car-1"), db.removed().externalIds())
        assertEquals(0, trips().size)
    }

    @Test fun `only the first place you sleep becomes home`() = runBlocking {
        val bach = 1.0 to 21.0
        stay(bach, t(18, 30), t(32)); processor.processWindow(t(18), t(32))
        assertEquals(CategoryTree.OTHER_ID, db.places().allNow().last().categoryId)
        db.places().delete(homeId); db.places().delete(db.places().allNow().last().id)
        processor.processWindow(t(18), t(32))
        assertEquals(CategoryTree.HOME_ID, db.places().allNow().last().categoryId)
    }

    @Test fun `a name you give while the map is being asked is kept`() = runBlocking {
        val p = PlaceEntity(name = "Place near 1.0000, 2.0000", lat = 1.0, lon = 2.0, radiusM = 50.0, categoryId = CategoryTree.OTHER_ID)
        val id = db.places().insert(p)
        repo.renamePlace(p.copy(id = id), "Climbing wall")
        repo.setPlaceCategory(p.copy(id = id), 4)
        repo.fillPlace(id, "12 Example Street", listOf("Shopping", "Supermarkets"), "shop/supermarket", "Town", "Country")
        val now = db.places().byIdNow(id)!!
        assertEquals("Climbing wall", now.name); assertEquals(4, now.categoryId); assertEquals("Town", now.city)
    }

    @Test fun `a car trip is drawn from one set of points`() {
        val car = (0..9).map { fix(it * 1_000L, 0.0, 0.0).copy(source = TripEntity.MILEAGE) }
        val phone = (0..2).map { fix(it * 4_000L + 500, 0.0, 0.0) }
        val trip = TripEntity(startMs = 0, endMs = 9_000, distanceM = 0.0, mode = "DRIVING", source = TripEntity.MILEAGE)
        assertEquals(car, trip.track(car + phone))
        assertEquals(phone, trip.track(phone))
        assertEquals(phone, trip.copy(source = "auto").track(car + phone))
    }

    /** No moment counts twice in the totals. */
    private suspend fun assertCountedOnce() {
        val counted = TimeSpent.entries(visits(), trips(), db.places().allNow()).sortedBy { it.startMs }
        counted.zipWithNext().forEach { (a, b) -> assertTrue(a.endMs <= b.startMs, "$a overlaps $b") }
    }

    @Test fun `a stop added during a drive cuts the drive in two`() = runBlocking {
        val far = 0.5 to 20.0
        stay(home, t(0), t(9)); travel(home, far, t(9), t(10)); stay(far, t(10), t(17)); processor.processWindow(t(0), t(17))
        repo.addManualVisit(repo.addPlace("Cafe", 0.25, 20.0, 3), t(9, 20), t(9, 40))
        repeat(2) {
            val (a, b) = trips()
            near(t(9), a.startMs); assertEquals(t(9, 20), a.endMs); assertEquals(t(9, 40), b.startMs); near(t(10), b.endMs)
            // 55.6 km in the hour, so each third is 18.5 km.
            assertEquals(18_500.0, a.distanceM, 1_500.0); assertEquals(18_500.0, b.distanceM, 1_500.0)
            assertCountedOnce()
            processor.processWindow(t(0), t(17))
        }
    }

    @Test fun `a trip corrected on the way keeps growing until you arrive`() = runBlocking {
        val far = 0.5 to 20.0; val half = 0.25 to 20.0
        nowIs(10, 30)
        stay(home, t(0), t(9)); travel(home, half, t(9), t(9, 30)); processor.processWindow(t(0), t(9, 30))
        repo.setTripMode(trips().single(), TravelMode.TRAIN)
        travel(half, far, t(9, 30), t(10)); stay(far, t(10), t(10, 30)); processor.processWindow(t(0), t(10, 30))
        val trip = trips().single()
        assertEquals("TRAIN", trip.mode)
        near(t(10), trip.endMs); assertEquals(55_600.0, trip.distanceM, 1_500.0)
        assertCountedOnce()
    }

    @Test fun `the walk from the car stays when the car trip arrives`() = runBlocking {
        val office = work.first + 900 * metre to work.second
        stay(home, t(0), t(8, 30)); travel(home, work, t(8, 30), t(8, 47)); travel(work, office, t(8, 47), t(8, 58), 1.35f); stay(office, t(8, 58), t(12))
        processor.processWindow(t(0), t(12))
        repo.saveCarTrip(TripEntity(startMs = t(8, 30), endMs = t(8, 47), distanceM = 4_000.0, mode = "DRIVING", source = TripEntity.MILEAGE, externalId = "car-1"), emptyList())
        repeat(2) {
            assertEquals(listOf("DRIVING", "WALKING"), trips().map { it.mode })
            assertEquals(900.0, trips().last().distanceM, 150.0)
            assertCountedOnce()
            processor.processWindow(t(0), t(12))
        }
    }

    @Test fun `how you said you travelled stays when the car trip is updated`() = runBlocking {
        val car = TripEntity(startMs = t(9), endMs = t(10), distanceM = 9_000.0, mode = "DRIVING", source = TripEntity.MILEAGE, externalId = "car-1")
        repo.saveCarTrip(car, emptyList())
        repo.setTripMode(trips().single(), TravelMode.BUS)
        repo.saveCarTrip(car.copy(endMs = t(10, 5), distanceM = 9_500.0), emptyList())
        val now = trips().single()
        assertEquals("BUS", now.mode); assertEquals(9_500.0, now.distanceM); assertEquals(t(10, 5), now.endMs)
    }

    @Test fun `a longer visit added over a corrected one goes around it`() = runBlocking {
        nowIs(17)
        stay(work, t(8), t(17)); processor.processWindow(t(8), t(17))
        val cafe = repo.addPlace("Cafe", work.first + 300 * metre, work.second, 3)
        val talk = repo.addPlace("Conference", work.first + 2_000 * metre, work.second, 2)
        repo.addManualVisit(cafe, t(12), t(12, 30)); repo.addManualVisit(talk, t(10), t(15))
        repeat(2) {
            assertEquals(listOf(workId, talk, cafe, talk, workId), visits().map { it.placeId })
            assertNoOverlap(); assertCountedOnce()
            processor.processWindow(t(8), t(17))
        }
    }

    @Test fun `a note at a stop stays with the joined trip and comes back when it's undone`() = runBlocking {
        val shop = 0.25 to 20.0; val far = 0.5 to 20.0
        stay(home, t(0), t(9)); travel(home, shop, t(9), t(9, 30))
        db.points().insertAll((0..4).map { fix(t(9, 30) + it * 5 * 60_000L, shop.first, shop.second) })
        travel(shop, far, t(9, 50), t(10, 20)); stay(far, t(10, 20), t(17)); processor.processWindow(t(0), t(17))
        repo.setNote(visits()[1], "Order the part")
        val (a, b) = trips()
        repo.joinTrips(a, b)
        assertEquals(listOf<String?>("Order the part"), Pauses.decode(trips().single().pauses).map { it.note })
        assertTrue(processor.undoTrip(trips().single()))
        assertEquals(2, trips().size)
        assertEquals(listOf(null, "Order the part", null), visits().map { it.note })
        assertCountedOnce()
    }

    @Test fun `overlaps left by earlier versions are tidied once and for all`() = runBlocking {
        fun kept(place: Long, from: Long, to: Long) = VisitEntity(startMs = from, endMs = to, placeId = place, source = "manual", locked = true, fixed = VisitEntity.FIXED_BOTH)
        db.visits().insertAll(listOf(kept(homeId, t(10), t(15)), kept(workId, t(12), t(12, 30))))
        db.trips().insertAll(listOf(TripEntity(startMs = t(9), endMs = t(10, 30), distanceM = 9_000.0, mode = "DRIVING")))
        repeat(2) {
            repo.mendOverlaps()
            assertEquals(listOf(homeId, workId, homeId), visits().map { it.placeId })
            assertEquals(listOf(t(9) to t(10)), trips().map { it.startMs to it.endMs })
            assertNoOverlap(); assertCountedOnce()
        }
    }

    @Test fun `heights are never asked for near a private place`() = runBlocking {
        repo.setPlacePrivate(db.places().byIdNow(homeId)!!, true)
        val near = db.nearPrivatePlaces()
        assertTrue(near(home.first, home.second)); assertTrue(near(home.first + 100 * metre, home.second)); assertFalse(near(work.first, work.second))
    }

    @Test fun `the whole track is exported in stretches, without the private part`() = runBlocking {
        repo.setPlacePrivate(db.places().byIdNow(homeId)!!, true)
        val days = listOf(0, 10, 45, 100)
        db.points().insertAll(days.map { fix(t(12) - it * 86_400_000L, work.first, work.second) } + fix(t(13), home.first, home.second))
        val out = StringBuilder().also { repo.exportGpx(it) }
        assertEquals(days.size, out.lines().count { "<trkpt" in it })
    }
}
