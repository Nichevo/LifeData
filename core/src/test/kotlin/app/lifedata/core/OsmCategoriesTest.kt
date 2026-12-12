package app.lifedata.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OsmCategoriesTest {
    @Test
    fun `maps common places`() {
        assertEquals(listOf("Shopping", "Supermarkets"), OsmCategories.pathFor("shop", "supermarket"))
        assertEquals(listOf("Shopping"), OsmCategories.pathFor("shop", "clothes"))
        assertEquals(listOf("Social", "Eating out"), OsmCategories.pathFor("amenity", "cafe"))
        assertEquals(listOf("Exercise"), OsmCategories.pathFor("leisure", "fitness_centre"))
        assertNull(OsmCategories.pathFor("building", "house"))
        assertNull(OsmCategories.pathFor("highway", "residential"))
    }
}
