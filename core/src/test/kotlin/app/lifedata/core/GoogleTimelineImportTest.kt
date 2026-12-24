package app.lifedata.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class GoogleTimelineImportTest {
    @Test
    fun `android on-device export`() {
        val text = """
        {"semanticSegments":[
          {"startTime":"2025-03-01T08:00:00.000+13:00","endTime":"2025-03-01T09:00:00.000+13:00",
           "visit":{"hierarchyLevel":0,"topCandidate":{"placeId":"abc","semanticType":"INFERRED_HOME","placeLocation":{"latLng":"-36.8485°, 174.7633°"}}}},
          {"startTime":"2025-03-01T09:00:00.000+13:00","endTime":"2025-03-01T09:20:00.000+13:00",
           "activity":{"distanceMeters":8200.5,"topCandidate":{"type":"IN_PASSENGER_VEHICLE"}}},
          {"startTime":"2025-03-01T09:00:00.000+13:00","endTime":"2025-03-01T11:00:00.000+13:00",
           "timelinePath":[{"point":"-36.85°, 174.76°","time":"2025-03-01T09:05:00.000+13:00"}]}
        ],"rawSignals":[]}
        """.trimIndent()
        val r = GoogleTimelineImport.parse(text)
        assertEquals("android-semanticSegments", r.format)
        assertEquals(1, r.visits.size)
        assertEquals(-36.8485, r.visits[0].lat, 1e-9)
        assertEquals("HOME", r.visits[0].semanticType)
        assertEquals(3_600_000L, r.visits[0].endMs - r.visits[0].startMs)
        assertEquals(TravelMode.DRIVING, r.trips.single().mode)
        assertEquals(1, r.points.size)
    }

    @Test
    fun `iphone style array export`() {
        val text = """
        [{"startTime":"2024-05-01T08:00:00.000Z","endTime":"2024-05-01T09:00:00.000Z",
          "visit":{"topCandidate":{"placeLocation":"geo:-41.2865,174.7762","semanticType":"Work","placeID":"x"}}},
         {"startTime":"2024-05-01T09:00:00.000Z","endTime":"2024-05-01T09:30:00.000Z",
          "activity":{"distanceMeters":"2100","topCandidate":{"type":"walking"}}},
         {"startTime":"2024-05-01T09:00:00.000Z","endTime":"2024-05-01T11:00:00.000Z",
          "timelinePath":[{"point":"geo:-41.28,174.77","durationMinutesOffsetFromStartTime":"10"}]}]
        """.trimIndent()
        val r = GoogleTimelineImport.parse(text)
        assertEquals("WORK", r.visits.single().semanticType)
        assertEquals(TravelMode.WALKING, r.trips.single().mode)
        assertEquals(2100.0, r.trips.single().distanceM)
        assertEquals(GoogleTimelineImport.parseTime("2024-05-01T09:10:00Z"), r.points.single().timeMs)
    }

    @Test
    fun `old takeout semantic history and records`() {
        val semantic = """
        {"timelineObjects":[
          {"placeVisit":{"location":{"latitudeE7":-368485000,"longitudeE7":1747633000,"name":"Corner Cafe","placeId":"p1"},
            "duration":{"startTimestamp":"2019-01-01T01:00:00Z","endTimestamp":"2019-01-01T02:00:00Z"}}},
          {"activitySegment":{"duration":{"startTimestampMs":"1546304400000","endTimestampMs":"1546306200000"},"distance":5000,"activityType":"IN_BUS"}}
        ]}
        """.trimIndent()
        val s = GoogleTimelineImport.parse(semantic)
        assertEquals("Corner Cafe", s.visits.single().name)
        assertEquals(TravelMode.BUS, s.trips.single().mode)

        val records = """{"locations":[{"latitudeE7":-368485000,"longitudeE7":1747633000,"accuracy":12,"timestamp":"2019-01-01T01:00:00.123Z"},{"latitudeE7":1,"longitudeE7":2,"timestampMs":"1546304400000"}]}"""
        val rec = GoogleTimelineImport.parse(records)
        assertEquals(2, rec.points.size)
        assertNotNull(rec.points.find { it.accuracyM == 12f })
    }

    @Test
    fun `unknown json gives empty result`() {
        assertEquals(true, GoogleTimelineImport.parse("""{"hello":1}""").isEmpty)
    }

    @Test
    fun `a motorbike ride is a drive, not a bike ride`() {
        val text = """{"semanticSegments":[{"startTime":"2025-12-01T17:00:00Z","endTime":"2025-12-01T17:30:00Z","activity":{"distanceMeters":4000,"topCandidate":{"type":"MOTORCYCLING"}}}]}"""
        assertEquals(TravelMode.DRIVING, GoogleTimelineImport.parse(text).trips.single().mode)
    }
}
