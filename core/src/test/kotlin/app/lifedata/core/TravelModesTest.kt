package app.lifedata.core

import kotlin.test.Test
import kotlin.test.assertEquals

class TravelModesTest {
    private val min = 60_000L

    @Test fun slowDriveIsAWalk() {
        // 792 m in 17 min, labelled as a drive.
        assertEquals(TravelMode.WALKING, TravelModes.decide(TravelMode.DRIVING, 792.0, 17 * min, emptyList()))
    }

    @Test fun realDriveStaysADrive() {
        assertEquals(TravelMode.DRIVING, TravelModes.decide(TravelMode.DRIVING, 8000.0, 12 * min, emptyList()))
        // Stop-start traffic: slow on average, but the phone saw 50 km/h.
        val pts = listOf(GeoPoint(0, 0.0, 0.0, 10f, 14f))
        assertEquals(TravelMode.DRIVING, TravelModes.decide(TravelMode.DRIVING, 1500.0, 15 * min, pts))
    }

    @Test fun fastWalkIsADrive() {
        assertEquals(TravelMode.DRIVING, TravelModes.decide(TravelMode.WALKING, 20000.0, 20 * min, emptyList()))
    }

    @Test fun noLabelUsesSpeed() {
        assertEquals(TravelMode.WALKING, TravelModes.decide(null, 2600.0, 30 * min, emptyList()))
    }
}
