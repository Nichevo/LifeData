package app.lifedata.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AreaTest {
    // A campus roughly 400 m x 300 m, with two buildings saved as places inside it.
    private val campus = listOf(-36.8500 to 174.7600, -36.8500 to 174.7645, -36.8527 to 174.7645, -36.8527 to 174.7600)
    private val work = KnownPlace(1, "Work", -36.8513, 174.7622, 75.0, 2, campus)
    private val cafe = KnownPlace(2, "Cafe", -36.8540, 174.7622, 40.0, 5)

    @Test fun insideBorderIsWorkEvenFarFromCentre() {
        assertEquals(1L, PlaceMatcher.match(-36.8502, 174.7642, listOf(work, cafe))?.id)
    }

    @Test fun justOutsideEdgeStillCounts() {
        assertEquals(1L, PlaceMatcher.match(-36.8498, 174.7620, listOf(work, cafe))?.id) // ~22 m north
    }

    @Test fun elsewhereFallsBackToRadius() {
        assertEquals(2L, PlaceMatcher.match(-36.8541, 174.7622, listOf(work, cafe))?.id)
        assertNull(PlaceMatcher.match(-36.8600, 174.7700, listOf(work, cafe)))
    }

    @Test fun roundTripsAndMeasures() {
        assertEquals(campus, Area.decode(Area.encode(campus)))
        assertEquals(400.0 * 300.0, Area.sizeM2(campus), 20_000.0)
    }
}
