package app.lifedata.core

import kotlin.test.Test
import kotlin.test.assertEquals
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

    @Test
    fun `notes with line breaks and control characters stay valid`() {
        val odd = "One\r\nTwo\tthree\u000Bfour\\\u0000"
        val json = Exporters.geoJson(listOf(row.copy(note = odd)))
        assertTrue(json.contains("""One\r\nTwo\tthree\u000bfour\\\u0000"""), json)
        val name = Exporters.gpx(emptyList(), "A\u0001 & <B>")
        assertTrue(name.contains("<name>A &amp; &lt;B&gt;</name>"), name)
    }

    @Test
    fun `a track written in stretches is the same as one written at once`() {
        val points = (0L..9L).map { GeoPoint(it * 1000, it.toDouble(), 2.0) }
        val out = StringBuilder()
        Exporters.gpx(out, "Trip") { write -> points.chunked(3).forEach(write) }
        assertEquals(Exporters.gpx(points, "Trip"), out.toString())
        assertEquals(10, out.lines().count { "<trkpt" in it })
        assertTrue(out.endsWith("</trkseg></trk>\n</gpx>\n"))
    }
}
