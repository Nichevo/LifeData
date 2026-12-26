package app.lifedata

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.lifedata.core.CategoryNode
import app.lifedata.core.CategoryTree
import app.lifedata.data.AppDatabase
import app.lifedata.data.PlaceEntity
import app.lifedata.data.Repository
import app.lifedata.data.VisitEntity
import app.lifedata.data.addGroup
import app.lifedata.data.deleteGroup
import app.lifedata.data.moveGroup
import app.lifedata.data.recolourGroup
import app.lifedata.data.renameGroup
import app.lifedata.data.setPlacesCategory
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Changing the groups, without losing places or having old ones come back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class GroupsTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository

    @Before fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        repo = Repository(db); repo.seedIfEmpty()
    }

    @After fun close() = db.close()

    private suspend fun tree() = CategoryTree(db.categories().allNow().map { CategoryNode(it.id, it.name, it.parentId, it.colorArgb) })
    private suspend fun path(id: Long) = tree().path(id).joinToString(" > ") { it.name }
    private suspend fun place(name: String, cat: Long?) = db.places().insert(PlaceEntity(name = name, lat = 1.0, lon = 2.0, radiusM = 60.0, categoryId = cat))
    private suspend fun groupOf(place: Long) = db.places().byIdNow(place)!!.categoryId

    @Test fun `deleting a group moves its places, visits and groups up`() = runBlocking {
        val friends = repo.addGroup("Friends", 3, 1); val close = repo.addGroup("Close friends", friends, 1)
        val flat = place("Flat", friends); val gym = place("Gym", 4)
        db.visits().insertAll(listOf(VisitEntity(startMs = 0, endMs = 9, placeId = gym, categoryOverrideId = friends)))
        repo.deleteGroup(friends)
        assertEquals(3L, groupOf(flat)); assertEquals(3L, db.visits().allNow().single().categoryOverrideId)
        assertEquals("Social > Close friends", path(close))
        repo.deleteGroup(3)
        assertEquals(CategoryTree.OTHER_ID, groupOf(flat)); assertEquals("Close friends", path(close))
    }

    @Test fun `groups LifeData needs stay`() = runBlocking {
        listOf(1L, 2L, 6L, 7L).forEach { repo.deleteGroup(it); repo.moveGroup(it, 3) }
        assertEquals(listOf("Home", "Work", "Travel", "Other"), listOf(1L, 2L, 6L, 7L).map { path(it) })
    }

    @Test fun `a deleted group isn't brought back by the next place of its kind`() = runBlocking {
        assertEquals(8L, repo.ensurePath(listOf("Shopping", "Supermarkets")))
        repo.deleteGroup(8)
        assertEquals(5L, repo.ensurePath(listOf("Shopping", "Supermarkets")))
        val own = repo.addGroup("Supermarkets", 5, 1)
        assertEquals(own, repo.ensurePath(listOf("Shopping", "Supermarkets")), "one you make yourself is used again")
        repo.deleteGroup(5)
        assertEquals(null, repo.ensurePath(listOf("Shopping", "Malls")))
    }

    @Test fun `new places still find a group you renamed or moved`() = runBlocking {
        repo.renameGroup(8, "Groceries"); repo.moveGroup(8, null)
        assertEquals(8L, repo.ensurePath(listOf("Shopping", "Supermarkets")))
        assertEquals("Groceries", path(8))
        repo.renameGroup(5, "  "); assertEquals("Shopping", path(5))
    }

    @Test fun `a group can't be put inside itself`() = runBlocking {
        val friends = repo.addGroup("Friends", 3, 1)
        repo.moveGroup(3, friends)
        assertEquals("Social > Friends", path(friends))
    }

    @Test fun `a new colour goes to the groups inside that matched`() = runBlocking {
        val own = repo.addGroup("Hardware", 5, 77)
        repo.recolourGroup(5, 99)
        assertEquals(listOf(99L, 99L, 77L), listOf(5L, 8L, own).map { tree().byId[it]!!.colorArgb })
    }

    @Test fun `places filed together stay where you put them`() = runBlocking {
        val a = place("A", null); val b = place("B", 5)
        repo.setPlacesCategory(listOf(a, b), 3)
        assertEquals(listOf<Long?>(3, 3), listOf(groupOf(a), groupOf(b)))
        assertTrue(db.places().allNow().all { it.categoryUserSet })
    }
}
