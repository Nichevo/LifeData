package app.lifedata.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RouteRulesTest {
    private val min = 60_000L
    private fun speeds(kmh: Double, n: Int = 40) = List(n) { (kmh / 3.6).toFloat() }

    @Test fun `a rule covers both directions and nothing else`() {
        val r = RouteRule(1, 2, TravelMode.CYCLING)
        assertTrue(r.covers(1, 2)); assertTrue(r.covers(2, 1))
        assertFalse(r.covers(1, 3)); assertFalse(r.covers(1, null)); assertFalse(r.covers(null, null))
    }

    @Test fun `an ordinary ride could be cycling, one at 60 couldn't`() {
        assertTrue(RouteRules.fits(TravelMode.CYCLING, 6_200.0, 19 * min, speeds(21.0)))
        assertFalse(RouteRules.fits(TravelMode.CYCLING, 6_200.0, 7 * min))
        // Held up at lights the average looks like a bike, but the speeds between them don't.
        assertFalse(RouteRules.fits(TravelMode.CYCLING, 6_200.0, 14 * min, speeds(60.0)))
    }

    @Test fun `one bad speed reading doesn't decide it`() =
        assertTrue(RouteRules.fits(TravelMode.CYCLING, 6_200.0, 19 * min, speeds(20.0) + speeds(130.0, 1)))

    @Test fun `a stroll isn't a drive or a flight`() {
        assertFalse(RouteRules.fits(TravelMode.DRIVING, 800.0, 9 * min, speeds(5.0)))
        assertFalse(RouteRules.fits(TravelMode.FLYING, 800.0, 9 * min))
        assertTrue(RouteRules.fits(TravelMode.WALKING, 800.0, 9 * min, speeds(5.0)))
    }

    @Test fun `the walk to the car isn't what the journey is about`() {
        val walk = JourneyLeg(Span(0, 5 * min), TravelMode.WALKING, 300.0, 1); val drive = JourneyLeg(Span(5 * min, 25 * min), TravelMode.DRIVING, 9_000.0, 2)
        assertEquals(2, RouteRules.mainLeg(Journey(1, 2, listOf(walk, drive), emptyList())).tripId)
    }
}
