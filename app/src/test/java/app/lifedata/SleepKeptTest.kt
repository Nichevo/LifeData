package app.lifedata

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lifedata.core.Asleep
import app.lifedata.core.CategoryNode
import app.lifedata.core.CategoryTree
import app.lifedata.core.LocalDays
import app.lifedata.core.Period
import app.lifedata.core.Rollups
import app.lifedata.core.Sleep
import app.lifedata.core.Span
import app.lifedata.data.AppDatabase
import app.lifedata.data.PlaceEntity
import app.lifedata.data.Repository
import app.lifedata.data.ShownTime
import app.lifedata.data.TimeSpent
import app.lifedata.data.VisitEntity
import app.lifedata.data.keepSleep
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Keeping what Health Connect knows about sleep, after it has forgotten it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SleepKeptTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private val days = LocalDays(ZoneId.systemDefault())
    private val day = LocalDate.now().minusDays(5)
    private fun at(d: LocalDate, h: Int) = days.startOf(d) + h * 3_600_000L
    private fun night(d: LocalDate) = Asleep(at(d, -2), at(d, 6), at(d, 6))
    private val all = Span(0, Long.MAX_VALUE / 2)
    private suspend fun kept() = db.sleeps().allNow().map { it.toCore() }

    @Before fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        repo = Repository(db); repo.seedIfEmpty()
    }

    @After fun close() = db.close()

    @Test fun `nights from before what was read are kept`() = runBlocking {
        val old = night(day.minusDays(60)); val changed = night(day).copy(endMs = at(day, 5))
        assertTrue(repo.keepSleep(all, listOf(old, night(day))))
        assertTrue(repo.keepSleep(Span(at(day.minusDays(20), 0), at(day, 48)), listOf(changed)))
        assertEquals(listOf(old, changed), kept())
        assertFalse(repo.keepSleep(Span(at(day.minusDays(20), 0), at(day, 48)), listOf(changed)))
    }

    @Test fun `a day you delete takes its sleep with it, for good`() = runBlocking {
        repo.keepSleep(all, listOf(night(day), night(day.plusDays(1))))
        repo.deleteDay(at(day, 0), days.startOf(day.plusDays(1)))
        assertEquals(listOf(night(day.plusDays(1))), kept())
        repo.keepSleep(all, listOf(night(day), night(day.plusDays(1))))
        assertEquals(listOf(night(day.plusDays(1))), kept())
    }

    @Test fun `a visit you delete leaves your sleep alone`() = runBlocking {
        val home = db.places().insert(PlaceEntity(name = "Home", lat = 1.0, lon = 2.0, radiusM = 60.0, categoryId = 1))
        db.visits().insertAll(listOf(VisitEntity(startMs = at(day, -5), endMs = at(day, 8), placeId = home)))
        repo.deleteVisit(db.visits().allNow().single())
        repo.keepSleep(all, listOf(night(day)))
        assertEquals(listOf(night(day)), kept())
    }

    @Test fun `Home is shown without sleep, and as before when it's off`() = runBlocking {
        val home = db.places().insert(PlaceEntity(name = "Home", lat = 1.0, lon = 2.0, radiusM = 60.0, categoryId = 1))
        db.visits().insertAll(listOf(VisitEntity(startMs = at(day, 0), endMs = at(day, 8), placeId = home)))
        val tree = CategoryTree(db.categories().allNow().map { CategoryNode(it.id, it.name, it.parentId, it.colorArgb) })
        val entries = TimeSpent.entries(db.visits().allNow(), emptyList(), db.places().allNow())
        fun hours(asleep: List<Asleep>) = ShownTime(entries, Rollups(tree, days), tree, asleep).let { s -> s.rollups.totals(s.entries, day, Period.DAY) }.filter { it.ms > 0 }.associate { it.category.id to it.ms / 3_600_000 }
        assertEquals(mapOf(Sleep.ID to 6L, 1L to 2L), hours(listOf(night(day))))
        assertEquals(mapOf(1L to 8L), hours(emptyList()))
    }
}
