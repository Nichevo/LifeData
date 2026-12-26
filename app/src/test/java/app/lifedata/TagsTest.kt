package app.lifedata

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lifedata.core.LocalDays
import app.lifedata.core.TagIds
import app.lifedata.core.TagKind
import app.lifedata.data.AppDatabase
import app.lifedata.data.PlaceEntity
import app.lifedata.data.Repository
import app.lifedata.data.TripEntity
import app.lifedata.data.VisitEntity
import app.lifedata.data.addTag
import app.lifedata.data.mergeTags
import app.lifedata.data.suggestTags
import app.lifedata.data.tagDay
import app.lifedata.data.tagTime
import app.lifedata.data.tagTrip
import app.lifedata.data.tagVisit
import app.lifedata.processing.DayProcessor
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
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TagsTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private val h = 3_600_000L

    @Before fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        repo = Repository(db); repo.seedIfEmpty()
        listOf("Home", "Cafe").forEach { db.places().insert(PlaceEntity(name = it, lat = 1.0, lon = 2.0, radiusM = 60.0, categoryId = 1)) }
        db.visits().insertAll(listOf(VisitEntity(startMs = 0, endMs = 8 * h, placeId = 1), VisitEntity(startMs = 9 * h, endMs = 11 * h, placeId = 2), VisitEntity(startMs = 12 * h, endMs = 30 * h, placeId = 1)))
        db.trips().insertAll(listOf(TripEntity(startMs = 8 * h, endMs = 9 * h, distanceM = 9000.0, mode = "DRIVING")))
    }

    @After fun close() = db.close()

    private suspend fun time() = tagTime(db.visits().allNow(), db.trips().allNow(), db.dayTags().allNow(), emptyList(), LocalDays(ZoneOffset.UTC))

    @Test fun `a tag counts its visits, trips and days once`() = runBlocking {
        val sam = repo.addTag("Sam", TagKind.PERSON)
        assertEquals(sam, repo.addTag(" sam ", TagKind.PROJECT))
        repo.tagVisit(db.visits().allNow()[1], sam, true); repo.tagTrip(db.trips().allNow()[0], sam, true)
        time().total(sam).let { assertEquals(3 * h, it.ms); assertEquals(1, it.visits); assertEquals(1, it.trips); assertEquals(listOf(2L to 2 * h, null to h), it.places) }
        repo.tagDay(LocalDate.EPOCH, sam, true)
        time().total(sam).let { assertEquals(23 * h, it.ms); assertEquals(3, it.visits) }
        repo.tagDay(LocalDate.EPOCH, sam, false); assertEquals(emptyList(), db.dayTags().allNow())
        assertEquals(h, time().total(sam, 0, 9 * h).ms)
    }

    @Test fun `tagged visits and trips are left alone by detection`() = runBlocking {
        val sam = repo.addTag("Sam", TagKind.PERSON)
        repo.tagVisit(db.visits().allNow()[1], sam, true); repo.tagTrip(db.trips().allNow()[0], sam, true)
        assertTrue(db.visits().allNow()[1].isKept); assertEquals("manual", db.trips().allNow()[0].source)
        repo.splitVisit(db.visits().allNow()[1], 10 * h)
        DayProcessor(db).processWindow(0, 30 * h)
        assertEquals(2 * h, time().total(sam, 9 * h, 11 * h).ms)
    }

    @Test fun `merging puts both tags' time under one`() = runBlocking {
        val a = repo.addTag("Kitchen", TagKind.PROJECT); val b = repo.addTag("New kitchen", TagKind.PROJECT)
        val v = db.visits().allNow()
        repo.tagVisit(v[0], a, true); repo.tagVisit(v[1], b, true); repo.tagVisit(v[1], a, true); repo.tagDay(LocalDate.EPOCH.plusDays(1), b, true)
        repo.mergeTags(b, a)
        assertEquals(listOf(a), db.tags().allNow().map { it.id })
        assertEquals(listOf(a), TagIds.decode(db.visits().allNow()[1].tags))
        assertEquals(16 * h, time().total(a).ms)
    }

    @Test fun `tags used at that place come first`() = runBlocking {
        val a = repo.addTag("Kitchen", TagKind.PROJECT); val sam = repo.addTag("Sam", TagKind.PERSON); val riley = repo.addTag("Riley", TagKind.PERSON)
        repo.tagVisit(db.visits().allNow()[0], a, true); repo.tagVisit(db.visits().allNow()[1], sam, true)
        val (here, others) = suggestTags(db.tags().allNow(), db.visits().allNow(), 2, except = emptyList())
        assertEquals(listOf(sam), here.map { it.id }); assertEquals(listOf(a, riley), others.map { it.id })
    }
}
