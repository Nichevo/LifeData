package app.lifedata

import app.lifedata.core.CategoryTree
import app.lifedata.core.TimeEntry
import app.lifedata.core.TravelMode
import app.lifedata.data.LookList
import app.lifedata.data.PlaceEntity
import app.lifedata.data.TripEntity
import org.junit.Test
import kotlin.test.assertEquals

class LookListTest {
    private val hour = 3_600_000L
    private val now = 1_000 * 24 * hour
    private val tree = CategoryTree(CategoryTree.DEFAULTS)
    private fun place(id: Long, name: String, category: Long? = 7, mine: Boolean = false) = PlaceEntity(id, name, 0.0, 0.0, 60.0, category, categoryUserSet = mine)
    private fun visits(place: Long, n: Int, category: Long = 7, ms: Long = hour) = List(n) { TimeEntry(it * 10 * hour, it * 10 * hour + ms, category, place) }
    private fun trip(mode: String, km: Double, mins: Int, source: String = "auto", ago: Long = hour) =
        TripEntity(mins.toLong(), now - ago, now - ago + mins * 60_000L, km * 1000, mode, source)

    @Test fun `places are listed once, most time first`() {
        val places = listOf(place(1, "Place near 1.0000, 2.0000"), place(2, "12a Example Street, Town"), place(3, "Riverside Hall"), place(4, "Library", mine = true), place(5, "Cafe", 3))
        val entries = visits(1, 2) + visits(2, 5) + visits(3, 3) + visits(4, 3) + visits(5, 3, 3)
        val look = LookList.of(places, entries, emptyList(), emptySet(), tree, now)
        assertEquals(listOf(2L, 1L), look.unnamed.map { it.place.id })
        assertEquals(listOf(3L), look.other.map { it.place.id }, "one you filed under Other yourself is settled")
        assertEquals(listOf(4L, 3L), look.other.single().likely, "the name first, then what you use most")
        assertEquals(3, look.size)
    }

    @Test fun `a name you said is fine moves on to its category`() {
        val look = LookList.of(listOf(place(1, "12 Example Street")), visits(1, 2), emptyList(), setOf(1), tree, now)
        assertEquals(0 to 1, look.unnamed.size to look.other.size)
    }

    @Test fun `one short stop isn't worth asking about`() {
        assertEquals(0, LookList.of(listOf(place(1, "Kerb")), visits(1, 1, ms = hour / 4), emptyList(), emptySet(), tree, now).size)
    }

    @Test fun `only recent trips nobody has confirmed are doubted`() {
        val trips = listOf(trip("WALKING", 9.4, 31), trip("WALKING", 9.4, 32, source = "manual"), trip("WALKING", 9.4, 33, ago = 90 * 24 * hour), trip("DRIVING", 6.0, 15))
        val t = LookList.of(emptyList(), emptyList(), trips, emptySet(), tree, now).trips.single()
        assertEquals(31L, t.trip.id)
        assertEquals(TravelMode.DRIVING, t.likely.first())
    }
}
