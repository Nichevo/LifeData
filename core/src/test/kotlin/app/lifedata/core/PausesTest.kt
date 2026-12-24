package app.lifedata.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PausesTest {
    @Test fun `pauses come back as they were`() {
        val p = listOf(Pause(1, 2, 3, 4, "manual", true, "Met \"Sam\"\nat noon", 3), Pause(5, 6, 7))
        assertEquals(p, Pauses.decode(Pauses.encode(p)))
        assertNull(Pauses.encode(emptyList()))
        assertEquals(emptyList(), Pauses.decode(null))
        assertEquals(emptyList(), Pauses.decode("not json"))
    }

    @Test fun `the distance inside a stretch is its share of the path`() {
        val m = 1 / 111_195.0
        val path = listOf(GeoPoint(0, 0.0, 0.0), GeoPoint(60_000, 600 * m, 0.0), GeoPoint(120_000, 1200 * m, 0.0))
        assertEquals(1200.0, Geo.pathLengthM(path, Span(-10, 500_000)), 1.0)
        assertEquals(600.0, Geo.pathLengthM(path, Span(30_000, 90_000)), 1.0)
        assertEquals(0.0, Geo.pathLengthM(path, Span(120_000, 500_000)), 0.0)
        assertEquals(0.0, Geo.pathLengthM(listOf(path[0], path[0]), Span(0, 10)), 0.0)
    }
}
