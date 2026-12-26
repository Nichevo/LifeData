package app.lifedata

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lifedata.core.CategoryTree
import app.lifedata.core.Span
import app.lifedata.data.AppDatabase
import app.lifedata.data.OutageEntity
import app.lifedata.data.PlaceEntity
import app.lifedata.data.PointEntity
import app.lifedata.data.Repository
import app.lifedata.data.VisitEntity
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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Time the recorder was off shows as a gap, and stays how you filled it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class GapsTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private lateinit var processor: DayProcessor

    private val home = 0.0 to 20.0
    private val work = 0.036 to 20.0 // 4 km away
    private var homeId = 0L
    private var workId = 0L
    private val midnight = 1_765_152_000_000L
    private fun t(h: Int, m: Int = 0) = midnight + h * 3_600_000L + m * 60_000L

    @Before fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        repo = Repository(db)
        processor = DayProcessor(db, { ZoneOffset.UTC })
        repo.seedIfEmpty()
        homeId = db.places().insert(PlaceEntity(name = "Home", lat = home.first, lon = home.second, radiusM = 60.0, categoryId = CategoryTree.HOME_ID))
        workId = db.places().insert(PlaceEntity(name = "Work", lat = work.first, lon = work.second, radiusM = 60.0, categoryId = 2))
    }

    @After fun close() = db.close()

    private suspend fun stay(at: Pair<Double, Double>, from: Long, to: Long) =
        db.points().insertAll((from..to step 15 * 60_000L).map { PointEntity(timeMs = it, lat = at.first, lon = at.second, accuracyM = 15f, speedMps = 0f) })

    /** At work until 14:00, then nothing until home at 18:00. */
    private suspend fun afternoonOff() {
        stay(work, t(8), t(14)); stay(home, t(18), t(22))
        db.outages().insert(OutageEntity(startMs = t(14, 5), endMs = t(17, 58)))
        processor.processWindow(t(0), t(22))
    }

    private suspend fun gaps(stopped: Boolean = false, now: Long = t(22)) = repo.gaps(t(0), t(24), stopped, now)
    private suspend fun visits() = db.visits().allNow().map { Triple(it.placeId, it.startMs, it.endMs) }

    @Test fun `an outage you moved during is left open, with the visits either side`() = runBlocking {
        afternoonOff()
        assertEquals(listOf(Triple(workId, t(8), t(14)), Triple(homeId, t(18), t(22))), visits())
        assertEquals(emptyList(), db.trips().allNow(), "a trip across the outage would be made up")
        val g = gaps().single()
        assertEquals(Span(t(14), t(18)), g.span)
        assertEquals(workId to homeId, g.before?.placeId to g.after?.placeId)
        assertFalse(g.removed)
    }

    @Test fun `still being there fills the gap for good`() = runBlocking {
        afternoonOff()
        val g = gaps().single()
        repo.fillGap(g, g.before!!)
        repeat(2) {
            assertEquals(listOf(Triple(workId, t(8), t(18)), Triple(homeId, t(18), t(22))), visits())
            assertEquals(emptyList(), gaps())
            processor.processWindow(t(0), t(22))
        }
    }

    @Test fun `having come home early fills it from the other side`() = runBlocking {
        afternoonOff()
        val g = gaps().single()
        repo.fillGap(g, g.after!!)
        repeat(2) {
            assertEquals(listOf(Triple(workId, t(8), t(14)), Triple(homeId, t(14), t(22))), visits())
            processor.processWindow(t(0), t(22))
        }
    }

    @Test fun `being somewhere else fills it exactly`() = runBlocking {
        afternoonOff()
        val gym = repo.addPlace("Gym", 0.02, 20.0, 4)
        repo.addManualVisit(gym, gaps().single().span.startMs, gaps().single().span.endMs)
        processor.processWindow(t(0), t(22))
        assertEquals(listOf(Triple(workId, t(8), t(14)), Triple(gym, t(14), t(18)), Triple(homeId, t(18), t(22))), visits())
    }

    @Test fun `a phone that was only quiet leaves no gap`() = runBlocking {
        stay(home, t(8), t(10)); stay(home, t(18), t(22))
        db.outages().insert(OutageEntity(startMs = t(10, 5), endMs = t(17, 58)))
        processor.processWindow(t(0), t(22))
        assertEquals(listOf(Triple(homeId, t(8), t(22))), visits())
        assertEquals(emptyList(), gaps())
    }

    @Test fun `time since the last visit is a gap only when recording has stopped`() = runBlocking {
        stay(work, t(8), t(14)); processor.processWindow(t(0), t(14))
        assertEquals(emptyList(), gaps(stopped = false, now = t(17)))
        assertEquals(Span(t(14), t(17)), gaps(stopped = true, now = t(17)).single().span)
    }

    @Test fun `a gap past midnight is whole from either day`() = runBlocking {
        db.visits().insertAll(listOf(VisitEntity(startMs = t(8), endMs = t(22), placeId = workId), VisitEntity(startMs = t(31), endMs = t(40), placeId = homeId)))
        val whole = Span(t(22), t(31))
        assertEquals(whole, repo.gaps(t(0), t(24), false, t(40)).single().span)
        assertEquals(whole, repo.gaps(t(24), t(48), false, t(40)).single().span)
    }

    @Test fun `what you deleted is told apart from what was missed`() = runBlocking {
        afternoonOff()
        repo.deleteVisit(db.visits().allNow().first())
        db.visits().insertAll(listOf(VisitEntity(startMs = t(1), endMs = t(8), placeId = homeId)))
        assertTrue(gaps().single().removed)
    }

    @Test fun `a pause is cut out even if you were back where you started`() = runBlocking {
        stay(home, t(8), t(14)); stay(home, t(18), t(22))
        db.outages().insert(OutageEntity(startMs = t(14), endMs = t(18), paused = true))
        processor.processWindow(t(0), t(22))
        assertEquals(listOf(Triple(homeId, t(8), t(14)), Triple(homeId, t(18), t(22))), visits())
        val g = gaps().single()
        assertEquals(Span(t(14), t(18)), g.span)
        assertTrue(g.paused); assertFalse(g.missed)
        val days = app.lifedata.core.LocalDays(ZoneOffset.UTC)
        assertEquals(0L, repo.health(days, stopped = false, gpsSince = null, now = t(22))!!.missedMs)
    }

    @Test fun `time missed after a pause is told apart from it`() = runBlocking {
        stay(home, t(8), t(14)); stay(work, t(20), t(22))
        db.outages().insert(OutageEntity(startMs = t(14), endMs = t(18), paused = true)); db.outages().insert(OutageEntity(startMs = t(18), endMs = t(20)))
        processor.processWindow(t(0), t(22))
        assertEquals(listOf(Span(t(14), t(18)) to true, Span(t(18), t(20)) to false), gaps().map { it.span to it.paused })
        assertEquals(homeId to null, gaps()[0].before?.placeId to gaps()[0].after?.placeId)
    }

    @Test fun `a pause still going on shows up to now`() = runBlocking {
        stay(home, t(8), t(14)); processor.processWindow(t(0), t(14))
        db.outages().insert(OutageEntity(startMs = t(14), endMs = t(18), paused = true))
        assertEquals(Span(t(14), t(16)) to true, gaps(stopped = true, now = t(16)).single().let { it.span to it.paused })
    }

    @Test fun `notes are exported, except at private places`() = runBlocking {
        afternoonOff()
        db.visits().allNow().forEach { repo.setNote(it, "Note at ${it.placeId}") }
        repo.setPlacePrivate(db.places().byIdNow(homeId)!!, true)
        assertEquals(listOf("Note at $workId", null), repo.exportRows().map { it.note })
    }
}
