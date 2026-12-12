package app.lifedata.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlacesTest {
    private val places = listOf(
        KnownPlace(1, "Home", 0.0, 0.0, 80.0, 1),
        KnownPlace(2, "Cafe", 0.0009, 0.0, 40.0, 3), // ~100 m north
    )

    @Test
    fun `matches nearest place within its radius`() {
        assertEquals(1L, PlaceMatcher.match(0.0001, 0.0, places)?.id)
        assertEquals(2L, PlaceMatcher.match(0.00085, 0.0, places)?.id)
        assertNull(PlaceMatcher.match(0.01, 0.0, places))
    }

    @Test
    fun `auto categorise`() {
        assertEquals(1L, AutoCategorise.forNewPlace("HOME", emptyList(), 0))
        assertEquals(1L, AutoCategorise.forNewPlace(null, emptyList(), 5))
        assertEquals(2L, AutoCategorise.forNewPlace(null, listOf(8, 8, 9, 7, 8), 0))
        assertEquals(CategoryTree.OTHER_ID, AutoCategorise.forNewPlace(null, listOf(13), 0))
    }
}
