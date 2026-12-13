package app.lifedata.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MileageLogTest {
    private val manifest = """
      { "schema": "mileagelog.manifest", "schema_version": 1, "includes_track": true, "trip_count": 2,
        "future_field": {"x": 1},
        "trips": [
          { "id": "a", "path": "trips/2026/a.json", "revision": "r1", "start_utc": "2026-12-12T19:05:10Z", "end_utc": "2026-12-12T19:31:44Z" },
          { "id": "b", "path": "trips/2026/b.json", "revision": "r2", "start_utc": "2026-12-12T21:00:00Z", "end_utc": "2026-12-12T21:20:00Z" }
        ],
        "deleted": [ { "id": "c", "deleted_at": "2026-12-13T19:12:05Z", "merged_into": "a" } ] }
    """

    private val trip = """
      { "schema": "mileagelog.trip", "schema_version": 1, "id": "a", "revision": "r1",
        "name": "Trip Sun 13 Dec, 08:05", "title": "Home → Work", "notes": null,
        "vehicle": { "id": "v", "name": "Hatchback", "kind": "petrol" },
        "start": { "time": "2026-12-13T08:05:10+13:00", "time_utc": "2026-12-12T19:05:10Z", "lat": -36.85, "lon": 174.70, "place": { "id": "p1", "name": "Home" } },
        "end": { "time": "2026-12-13T08:31:44+13:00", "time_utc": "2026-12-12T19:31:44Z", "lat": -36.86, "lon": 174.75, "place": { "id": "p2", "name": "Work" } },
        "distance_km": 14.212, "duration_s": 1594, "moving_s": 1310, "max_kmh": 82.4,
        "stops": [ { "arrive_utc": "2026-12-12T19:15:02Z", "depart_utc": "2026-12-12T19:19:40Z", "duration_s": 278, "lat": -36.855, "lon": 174.72, "name": null, "place": null } ],
        "roads": { "traffic_lights_passed": 11, "stopped_at_lights": 4, "wait_at_lights_s": 212 },
        "weather": { "temp_c": 17.5, "label": "Partly cloudy" },
        "expenses": [ { "kind": "parking", "description": "Parking", "amount": 4.0, "currency": "NZD" } ],
        "track": { "fields": ["t_utc", "lat", "lon", "speed_mps", "alt_m", "accuracy_m"],
          "points": [ [1765566310, -36.8501, 174.7001, 0.0, 41.2, 5], [1765566312, -36.85013, 174.70025, null, null, null] ] } }
    """

    @Test fun readsManifest() {
        val m = MileageLog.parseManifest(manifest)
        assertEquals(listOf("a", "b"), m.trips.map { it.id })
        assertEquals("a", m.deleted.single().mergedInto)
    }

    @Test fun plansOnlyChangedAndRemoved() {
        val m = MileageLog.parseManifest(manifest)
        val p = MileageLog.plan(m, mapOf("a" to "r1", "b" to "old", "c" to "r9", "gone" to "r3"))
        assertEquals(listOf("b"), p.fetch.map { it.id })
        assertEquals(mapOf("c" to "a", "gone" to null), p.remove.associate { it.id to it.mergedInto })
    }

    @Test fun readsTrip() {
        val t = MileageLog.parseTrip(trip)
        assertEquals("Home → Work", t.title)
        assertEquals(1594_000L, t.endMs - t.startMs)
        assertEquals(14.212, t.distanceKm!!, 0.0001)
        assertEquals(1, t.stops.size)
        assertEquals(2, t.track.size)
        assertEquals(1765566310_000L, t.track[0].timeMs)
        assertEquals(null, t.track[1].speedMps)
        assertEquals("Partly cloudy", t.weather)
        assertEquals(listOf("Parking" to 4.0), t.expenses)
        assertTrue("track" !in MileageLog.withoutTrack(trip))
    }

    @Test fun refusesNewerVersion() {
        assertFailsWith<MileageLog.NewerVersionException> { MileageLog.parseManifest("""{"schema_version": 2, "trips": []}""") }
    }
}
