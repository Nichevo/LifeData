package app.lifedata.core

import java.time.Instant

/** A row ready for export: a visit or a trip with its resolved names. */
data class ExportRow(
    val kind: String, // "visit" or "trip"
    val startMs: Long,
    val endMs: Long,
    val placeName: String?,
    val categoryPath: String?,
    val mode: TravelMode?,
    val distanceM: Double?,
    val lat: Double?,
    val lon: Double?,
    /** Your own note about a visit. */
    val note: String? = null,
)

/** Plain, open formats so the data can be used anywhere. */
object Exporters {
    fun csv(rows: List<ExportRow>): String = buildString {
        appendLine("kind,start_utc,end_utc,duration_min,place,category,mode,distance_m,lat,lon,note")
        for (r in rows) {
            appendLine(
                listOf(
                    r.kind,
                    Instant.ofEpochMilli(r.startMs).toString(),
                    Instant.ofEpochMilli(r.endMs).toString(),
                    ((r.endMs - r.startMs) / 60_000).toString(),
                    r.placeName.orEmpty(),
                    r.categoryPath.orEmpty(),
                    r.mode?.name.orEmpty(),
                    r.distanceM?.let { "%.0f".format(it) }.orEmpty(),
                    r.lat?.toString().orEmpty(),
                    r.lon?.toString().orEmpty(),
                    r.note.orEmpty(),
                ).joinToString(",") { csvCell(it) }
            )
        }
    }

    fun geoJson(rows: List<ExportRow>): String {
        val features = rows.filter { it.lat != null && it.lon != null }.joinToString(",\n") { r ->
            val props = listOf(
                "kind" to r.kind,
                "start" to Instant.ofEpochMilli(r.startMs).toString(),
                "end" to Instant.ofEpochMilli(r.endMs).toString(),
                "place" to r.placeName,
                "category" to r.categoryPath,
                "note" to r.note,
            ).filter { it.second != null }
                .joinToString(",") { (k, v) -> "\"$k\":\"${jsonEscape(v!!)}\"" }
            """{"type":"Feature","geometry":{"type":"Point","coordinates":[${r.lon},${r.lat}]},"properties":{$props}}"""
        }
        return "{\"type\":\"FeatureCollection\",\"features\":[\n$features\n]}\n"
    }

    fun gpx(points: List<GeoPoint>, name: String = "LifeData export"): String = buildString { gpx(this, name) { it(points) } }

    /**
     * Writes a track to [out] a stretch at a time, because years of points don't fit in memory at once.
     * [stretches] passes them on in order.
     */
    inline fun gpx(out: Appendable, name: String, stretches: ((List<GeoPoint>) -> Unit) -> Unit) {
        out.append(gpxStart(name))
        stretches { points -> points.sortedBy { it.timeMs }.forEach { out.append(gpxPoint(it)) } }
        out.append(GPX_END)
    }

    fun gpxStart(name: String) = """<?xml version="1.0" encoding="UTF-8"?>
<gpx version="1.1" creator="LifeData" xmlns="http://www.topografix.com/GPX/1/1">
  <trk><name>${xmlEscape(name)}</name><trkseg>
"""
    fun gpxPoint(p: GeoPoint) = """    <trkpt lat="${p.lat}" lon="${p.lon}"><time>${Instant.ofEpochMilli(p.timeMs)}</time></trkpt>""" + "\n"
    const val GPX_END = "  </trkseg></trk>\n</gpx>\n"

    private fun csvCell(s: String) =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    private fun jsonEscape(s: String) = buildString(s.length) {
        for (c in s) when {
            c == '"' || c == '\\' -> append('\\').append(c)
            c == '\n' -> append("\\n")
            c == '\t' -> append("\\t")
            c == '\r' -> append("\\r")
            c < ' ' -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
    }

    /** Control characters aren't allowed in XML at all. */
    private fun xmlEscape(s: String) = s.filter { it >= ' ' || it == '\n' || it == '\t' }.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
