package app.lifedata.core

import app.lifedata.core.Presence.Change
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PresenceTest {
    private val metre = 1 / 111_195.0
    private val home = KnownPlace(1, "Home", 0.0, 20.0, 60.0, 1)
    private val site = home.copy(area = listOf(-500 * metre to 20.0 - 500 * metre, -500 * metre to 20.0 + 500 * metre, 500 * metre to 20.0 + 500 * metre, 500 * metre to 20.0 - 500 * metre))

    @Test fun `going from one place to another is leaving, then arriving`() {
        assertEquals(listOf(Change(1, false), Change(2, true)), Presence.changes(1, 2))
        assertEquals(listOf(Change(2, true)), Presence.changes(null, 2))
        assertEquals(listOf(Change(1, false)), Presence.changes(1, null))
        assertEquals(emptyList(), Presence.changes(1, 1))
    }

    @Test fun `pottering outside or a poor fix isn't leaving`() {
        assertFalse(Presence.hasLeft(home, 120 * metre, 20.0, 10.0))
        assertFalse(Presence.hasLeft(home, 900 * metre, 20.0, 400.0))
        assertTrue(Presence.hasLeft(home, 200 * metre, 20.0, 10.0))
    }

    @Test fun `anywhere inside a border you've drawn is still there`() {
        assertFalse(Presence.hasLeft(site, 450 * metre, 20.0, 10.0))
        assertFalse(Presence.hasLeft(site, 560 * metre, 20.0, 10.0))
        assertTrue(Presence.hasLeft(site, 650 * metre, 20.0, 10.0))
    }
}
