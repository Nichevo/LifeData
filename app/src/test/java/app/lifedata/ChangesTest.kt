package app.lifedata

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lifedata.core.ChangeWhat
import app.lifedata.core.ChangeWords
import app.lifedata.core.Span
import app.lifedata.core.TagKind
import app.lifedata.core.TravelMode
import app.lifedata.data.AppDatabase
import app.lifedata.data.Noted
import app.lifedata.data.PlaceEntity
import app.lifedata.data.PointEntity
import app.lifedata.data.Repository
import app.lifedata.data.RouteRuleEntity
import app.lifedata.data.SleepEntity
import app.lifedata.data.TripEntity
import app.lifedata.data.VisitEntity
import app.lifedata.data.addGroup
import app.lifedata.data.addTag
import app.lifedata.data.deleteGroup
import app.lifedata.data.deleteTag
import app.lifedata.data.mergeTags
import app.lifedata.data.noted
import app.lifedata.data.setPlacesCategory
import app.lifedata.data.setTripModes
import app.lifedata.data.tagDay
import app.lifedata.data.tagVisit
import app.lifedata.data.undoChange
import app.lifedata.processing.DayProcessor
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Undo puts everything back exactly as it was. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ChangesTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private var home = 0L; private var cafe = 0L; private var gym = 0L
    private val h = 3_600_000L
    private val m = 60_000L

    @Before fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        repo = Repository(db); repo.seedIfEmpty()
        home = place("Home", 1.0, 1); cafe = place("Cafe", 1.1, 7); gym = place("Gym", 1.2, 4)
        db.visits().insertAll(listOf(
            VisitEntity(startMs = 0, endMs = 8 * h, placeId = home), VisitEntity(startMs = 8 * h + 10 * m, endMs = 9 * h, placeId = cafe),
            VisitEntity(startMs = 9 * h + 20 * m, endMs = 10 * h, placeId = gym, note = "Legs"), VisitEntity(startMs = 11 * h, endMs = 24 * h, placeId = home),
        ))
        db.trips().insertAll(listOf(
            TripEntity(startMs = 8 * h, endMs = 8 * h + 10 * m, distanceM = 1500.25, mode = "DRIVING"), TripEntity(startMs = 9 * h, endMs = 9 * h + 20 * m, distanceM = 9000.0, mode = "DRIVING"),
            TripEntity(startMs = 10 * h, endMs = 10 * h + 20 * m, distanceM = 5000.0, mode = "DRIVING"), TripEntity(startMs = 10 * h + 30 * m, endMs = 11 * h, distanceM = 7000.0, mode = "DRIVING"),
        ))
    }

    @After fun close() = db.close()

    private suspend fun place(name: String, at: Double, cat: Long) = db.places().insert(PlaceEntity(name = name, lat = at, lon = 2.0, radiusM = 60.0, categoryId = cat))
    private suspend fun all(): List<Any> = db.visits().allNow() + db.trips().allNow() + db.places().allNow().sortedBy { it.id } + db.categories().allNow().sortedBy { it.id } + db.removed().spansBetween(0, Long.MAX_VALUE) +
        db.points().between(0, Long.MAX_VALUE) + db.sleeps().allNow() + db.routeRules().allNow() + db.journeyMarks().allNow() + db.awayEdits().allNow() + db.tags().allNow() + db.dayTags().allNow()
    private suspend fun visit(place: Long) = db.visits().allNow().first { it.placeId == place }
    private suspend fun changes(): List<Noted> = noted(db.changes().sinceNow(0))

    /** Does something, checks what it's called, and undoes it. */
    private suspend fun undoes(what: ChangeWhat, change: suspend () -> Unit) {
        val was = all(); val before = changes().size
        change()
        assertTrue(all() != was, "$what changed nothing")
        val n = changes().first()
        assertEquals(what, n.what); assertEquals(before + 1, changes().size)
        assertTrue(repo.undoChange(n.id)); assertEquals(was, all(), "$what")
        assertNotNull(changes().first().undoneMs)
        assertFalse(repo.undoChange(n.id), "undone twice")
    }

    private suspend fun words(n: Noted) = db.places().allNow().associate { it.id to it.name }.let { places ->
        val tags = db.tags().allNow().associate { it.id to it.name }
        val groups = db.categories().allNow().associate { it.id to it.name }
        ChangeWords(n.set, n.what, places::get, groups::get, { 0 }, { "day ${it / (24 * h) + 1}" }, { s -> "${s.startMs / h}:%02d to ${s.endMs / h}:%02d".format(s.startMs / m % 60, s.endMs / m % 60) },
            { "${it / h}:%02d".format(it / m % 60) }, { "${it / m}m" }, { "$it m" }, { it.lowercase() }, tags::get)
    }

    @Test fun `every correction can be undone exactly`() = runBlocking {
        undoes(ChangeWhat.DELETED_VISIT) { repo.deleteVisit(visit(cafe)) }
        undoes(ChangeWhat.VISIT_GROUP) { repo.reclassifyVisit(visit(cafe), 4) }
        undoes(ChangeWhat.MOVED_VISIT) { repo.changeVisitPlace(visit(cafe), gym) }
        undoes(ChangeWhat.VISIT_TIMES) { repo.setVisitTimes(visit(gym), 8 * h + 30 * m, 10 * h + 10 * m) }
        undoes(ChangeWhat.SPLIT_VISIT) { repo.splitVisit(visit(home), 4 * h) }
        undoes(ChangeWhat.ADDED_VISIT) { repo.addManualVisit(cafe, 7 * h, 12 * h) }
        undoes(ChangeWhat.NOTE) { repo.setNote(visit(gym), "Arms") }
        undoes(ChangeWhat.TRIP_TYPE) { repo.setTripMode(db.trips().allNow()[0], TravelMode.CYCLING) }
        undoes(ChangeWhat.TRIP_TYPE) { repo.setTripModes(db.trips().allNow().map { it.id }, TravelMode.BUS) }
        undoes(ChangeWhat.JOINED_TRIPS) { db.trips().allNow().let { repo.joinTrips(it[2], it[3]) } }
        undoes(ChangeWhat.JOURNEY) { repo.markJourney(Span(9 * h, 10 * h), true) }
        undoes(ChangeWhat.PLACE_NAME) { repo.renamePlace(db.places().byIdNow(gym)!!, "Work") }
        undoes(ChangeWhat.PLACE_PRIVATE) { repo.setPlacePrivate(db.places().byIdNow(gym)!!, true) }
        undoes(ChangeWhat.PLACE_GROUP) { repo.setPlacesCategory(listOf(gym, cafe), 3) }
    }

    @Test fun `a merged place comes back with its visits and its rule`() = runBlocking {
        db.routeRules().insert(RouteRuleEntity(placeA = home, placeB = cafe, mode = "WALKING"))
        undoes(ChangeWhat.MERGED_PLACES) { repo.mergePlaces(db.places().byIdNow(cafe)!!, db.places().byIdNow(gym)!!) }
        undoes(ChangeWhat.PLACE_BORDER) { repo.setPlaceArea(db.places().byIdNow(cafe)!!, listOf(0.9 to 1.9, 1.3 to 1.9, 1.3 to 2.1, 0.9 to 2.1)) }
        assertEquals("Drew a border", words(changes().first()).title)
        assertEquals("Cafe. 2 places inside it folded in", words(changes().first()).detail)
    }

    @Test fun `a deleted day comes back with its points and sleep`() = runBlocking {
        db.points().insertAll((0..20).map { PointEntity(timeMs = it * h, lat = 1.05 + it / 7.0, lon = 2.0, accuracyM = 12.3f, speedMps = if (it % 2 == 0) null else 1.1f) })
        db.sleeps().insertAll(listOf(SleepEntity(startMs = 0, endMs = 6 * h, wokeMs = 6 * h)))
        undoes(ChangeWhat.DELETED_DAY) { repo.deleteDay(0, 24 * h) }
        assertEquals("day 1. 4 visits, 4 trips", words(changes().first()).detail)
        assertEquals("Everything from that day comes back: 4 visits, 4 trips and the GPS points.", words(changes().first()).undoing)
    }

    @Test fun `a deleted group or tag comes back on everything`() = runBlocking {
        val friends = repo.addGroup("Friends", 3, 1); repo.setPlacesCategory(listOf(cafe), friends)
        undoes(ChangeWhat.DELETED_GROUP) { repo.deleteGroup(friends) }
        val sam = repo.addTag("Sam", TagKind.PERSON); val riley = repo.addTag("Riley", TagKind.PERSON)
        repo.tagVisit(visit(cafe), sam, true); repo.tagVisit(visit(gym), riley, true); repo.tagDay(LocalDate.of(1970, 1, 3), sam, true)
        undoes(ChangeWhat.DELETED_TAG) { repo.deleteTag(sam) }
        undoes(ChangeWhat.MERGED_TAGS) { repo.mergeTags(sam, riley) }
        assertEquals("Sam into Riley", words(changes().first()).detail)
    }

    @Test fun `the later of two changes to one visit has to be undone first`() = runBlocking {
        val was = all()
        repo.reclassifyVisit(visit(cafe), 4)
        repo.setPlacePrivate(db.places().byIdNow(home)!!, true)
        repo.setVisitTimes(visit(cafe), 8 * h + 10 * m, 8 * h + 50 * m)
        val (times, private, group) = changes()
        assertEquals(times.id, group.under?.id); assertNull(private.under)
        assertFalse(repo.undoChange(group.id))
        assertTrue(repo.undoChange(times.id)); assertNull(changes()[2].under)
        assertTrue(repo.undoChange(group.id)); assertTrue(repo.undoChange(private.id))
        assertEquals(was, all())
    }

    @Test fun `what was found out since is kept`() = runBlocking {
        repo.setPlaceCategory(db.places().byIdNow(cafe)!!, 4)
        repo.fillPlace(cafe, null, null, "amenity/cafe", "Town", "Country")
        assertTrue(repo.undoChange(changes().first().id))
        db.places().byIdNow(cafe)!!.let { assertEquals(7L, it.categoryId); assertEquals("Town", it.city) }
    }

    @Test fun `what detection put there since makes way`() = runBlocking {
        repo.changeVisitPlace(visit(home).copy(), home)
        repo.setVisitTimes(visit(gym), 9 * h + 20 * m, 9 * h + 40 * m)
        db.visits().insertAll(listOf(VisitEntity(startMs = 9 * h + 40 * m, endMs = 10 * h, placeId = cafe)))
        db.trips().insertAll(listOf(TripEntity(startMs = 9 * h + 45 * m, endMs = 10 * h, distanceM = 900.0, mode = "WALKING")))
        assertTrue(repo.undoChange(changes().first().id))
        assertEquals(listOf(home, cafe, gym, home), db.visits().allNow().map { it.placeId })
        assertEquals(4, db.trips().allNow().size)
    }

    @Test fun `detection runs after an undo without changing it`() = runBlocking {
        val was = db.visits().allNow()
        repo.deleteVisit(visit(gym)); assertTrue(repo.undoChange(changes().first().id))
        DayProcessor(db).processWindow(0, 24 * h)
        assertEquals(was, db.visits().allNow())
    }

    @Test fun `after 30 days a change is final`() = runBlocking {
        repo.deleteVisit(visit(cafe))
        val id = changes().first().id
        assertFalse(repo.undoChange(id, now = System.currentTimeMillis() + 31 * 24 * h))
        repo.deleteEverything()
        assertEquals(emptyList(), changes())
    }

    @Test fun `saying it is right as it is leaves nothing to undo`() = runBlocking {
        repo.confirmTrip(db.trips().allNow()[0]); repo.setNote(visit(gym), "Legs")
        assertEquals(emptyList(), changes())
    }

    @Test fun `changes are put in words`() = runBlocking {
        repo.deleteVisit(visit(cafe))
        words(changes().first()).let { assertEquals("Deleted a visit", it.title); assertEquals("Cafe, day 1, 8:10 to 9:00", it.detail); assertEquals("Cafe comes back, 8:10 to 9:00.", it.undoing) }
        repo.setVisitTimes(visit(gym), 9 * h + 20 * m, 9 * h + 50 * m)
        words(changes().first()).let { assertEquals("Gym, day 1. Now 9:20 to 9:50, was 9:20 to 10:00", it.detail); assertEquals("Gym goes back to 9:20 to 10:00.", it.undoing) }
        repo.splitVisit(visit(home), 4 * h); assertEquals("Home, day 1, at 4:00", words(changes().first()).detail)
        repo.setTripMode(db.trips().allNow()[0], TravelMode.CYCLING)
        words(changes().first()).let { assertEquals("Changed a trip to cycling", it.title); assertEquals("Was driving. day 1, 8:00 to 8:10, 1500.25 m", it.detail) }
        db.trips().allNow().let { repo.joinTrips(it[2], it[3]) }
        words(changes().first()).let { assertEquals("day 1, 10:00 to 11:00, over a 10m stop", it.detail); assertEquals("It becomes two trips again.", it.undoing) }
        repo.mergePlaces(db.places().byIdNow(gym)!!, db.places().byIdNow(home)!!)
        words(changes().first()).let { assertEquals("Gym into Home, 1 visit moved", it.detail); assertEquals("Gym becomes a place of its own again, with its 1 visit.", it.undoing) }
        repo.setPlaceCategory(db.places().byIdNow(home)!!, 3)
        words(changes().first()).let { assertEquals("Moved a place to Social", it.title); assertEquals("Home was under Home", it.detail) }
    }
}
