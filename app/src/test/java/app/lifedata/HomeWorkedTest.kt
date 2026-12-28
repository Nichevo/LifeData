package app.lifedata

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lifedata.core.DayFeed
import app.lifedata.core.HomeWorkDay
import app.lifedata.core.LocalDays
import app.lifedata.core.Span
import app.lifedata.core.Tracked
import app.lifedata.core.WorkHours
import app.lifedata.data.AppDatabase
import app.lifedata.data.PlaceEntity
import app.lifedata.data.Repository
import app.lifedata.data.VisitEntity
import app.lifedata.data.changeUsualHours
import app.lifedata.data.forgetHomeWork
import app.lifedata.data.keepTracked
import app.lifedata.data.dayFeed
import app.lifedata.data.notFromHome
import app.lifedata.data.undoChange
import app.lifedata.data.worked
import app.lifedata.data.workedFromHome
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What you've said about working from home. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HomeWorkedTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private val day = LocalDate.of(2026, 12, 15)
    private val usual = WorkHours()
    private fun usually(d: LocalDate) = HomeWorkDay(d, usual.startMin, usual.endMin)
    private suspend fun worked() = db.worked().said

    @Before fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        repo = Repository(db); repo.seedIfEmpty()
    }

    @After fun close() = db.close()

    @Test fun `a day has one answer, and it can be undone`() = runBlocking {
        repo.workedFromHome(listOf(usually(day)))
        repo.workedFromHome(listOf(HomeWorkDay(day, 600, 900)))
        assertEquals(listOf(HomeWorkDay(day, 600, 900)), worked())
        repo.notFromHome(day)
        assertEquals(emptyList(), worked()); assertEquals(1, db.homeWork().allNow().size)
        assertTrue(repo.undoChange(db.changes().sinceNow(0).maxBy { it.id }.id))
        assertEquals(listOf(HomeWorkDay(day, 600, 900)), worked())
    }

    @Test fun `new usual hours leave days with hours of their own alone`() = runBlocking {
        val own = HomeWorkDay(day.plusDays(1), 600, 900)
        repo.workedFromHome(listOf(usually(day), own))
        repo.changeUsualHours(usual, usual.copy(startMin = 540))
        assertEquals(listOf(HomeWorkDay(day, 540, 1020), own), worked())
    }

    @Test fun `a day you delete takes its hours with it`() = runBlocking {
        val days = LocalDays(ZoneId.systemDefault())
        repo.workedFromHome(listOf(usually(day), usually(day.plusDays(1))))
        repo.deleteDay(days.startOf(day), days.startOf(day.plusDays(1)))
        assertEquals(listOf(usually(day.plusDays(1))), worked())
    }

    @Test fun `hours from the tracker follow it, and give way to yours`() = runBlocking {
        val days = LocalDays(ZoneId.systemDefault()); val from = days.startOf(day); val h = 3_600_000L
        val whole = Span(from, days.startOf(day.plusDays(1)))
        val a = Tracked("a", from + 9 * h, from + 12 * h, "Planning", tags = listOf("Team", "Budget"), note = "Plan", colorArgb = 0xFF102030); val b = Tracked("b", from + 12 * h, from + 13 * h, "Break", work = false)
        assertTrue(repo.keepTracked(whole, listOf(a, b))); assertFalse(repo.keepTracked(whole, listOf(a, b)))
        assertEquals(listOf(a, b), db.worked().tracked)
        assertEquals(listOf(Span(a.startMs, a.endMs)), db.worked().spans(days))
        repo.notFromHome(day); assertEquals(emptyList(), db.worked().spans(days))
        repo.forgetHomeWork(day); db.tracked().setWork("Break", true)
        assertEquals(listOf(Span(a.startMs, b.endMs)), db.worked().spans(days))
        assertTrue(repo.keepTracked(whole, listOf(a.copy(endMs = from + 10 * h)))); assertEquals(listOf(Span(a.startMs, from + 10 * h)), db.worked().spans(days))
    }

    @Test fun `the day's file counts it as Work, and the visit stays Home`() = runBlocking {
        val days = LocalDays(ZoneId.systemDefault())
        val home = db.places().insert(PlaceEntity(name = "Home", lat = 1.0, lon = 2.0, radiusM = 60.0, categoryId = 1))
        db.visits().insertAll(listOf(VisitEntity(startMs = days.startOf(day), endMs = days.startOf(day.plusDays(1)), placeId = home)))
        repo.workedFromHome(listOf(usually(day)))
        val f = repo.dayFeed(day, days, DayFeed.Part.entries.toSet())!!
        assertContains(f, """"Home":930"""); assertContains(f, """"Work":510"""); assertContains(f, """"group":"Home"""")
    }
}
