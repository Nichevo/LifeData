package app.lifedata.core

import kotlin.test.Test
import kotlin.test.assertTrue

class ExportersTest {
    private val row = ExportRow("visit", 0, 3_600_000, "Café, \"the\" corner", "Social", null, null, -36.8, 174.7)

    @Test
    fun `csv quotes awkward cells`() {
        val csv = Exporters.csv(listOf(row))
        assertTrue(csv.lines()[1].contains("\"Café, \"\"the\"\" corner\""))
        assertTrue(csv.lines()[1].contains(",60,"))
    }

    @Test
    fun `geojson and gpx are well formed enough`() {
        val gj = Exporters.geoJson(listOf(row))
        assertTrue(gj.contains("\"coordinates\":[174.7,-36.8]"))
        assertTrue(gj.contains("\\\"the\\\""))
        val gpx = Exporters.gpx(listOf(GeoPoint(0, 1.0, 2.0)))
        assertTrue(gpx.contains("<trkpt lat=\"1.0\" lon=\"2.0\"><time>1970-01-01T00:00:00Z</time>"))
    }
}
