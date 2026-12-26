package app.lifedata.ui

import app.lifedata.core.DarkColors
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.expressions.Expression
import org.json.JSONObject

/** A photo shown on the map where it was taken. */
data class MapPhoto(val lat: Double, val lon: Double, val badge: android.graphics.Bitmap)

/** A pin on the map: a visit or place, drawn as a coloured dot. */
data class MapPin(val lat: Double, val lon: Double, val colorArgb: Long, val highlight: Boolean = false, val label: String? = null)

private const val LIGHT_STYLE = "https://tiles.openfreemap.org/styles/liberty"
private const val DARK_STYLE = "https://tiles.openfreemap.org/styles/dark"

/**
 * OpenStreetMap-based map (OpenFreeMap tiles: free, no key). Shows the route as a line
 * and visits as coloured dots, and zooms to fit them.
 */
@Composable
fun DayMap(
    route: List<Pair<Double, Double>>,
    pins: List<MapPin>,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    area: List<Pair<Double, Double>>? = null,
    /** Several routes, each with its own colour (e.g. one per trip, coloured by how you travelled). */
    routes: List<Pair<List<Pair<Double, Double>>, Long>> = emptyList(),
    /** When set, taps on the map are passed back (used to draw a place's border). */
    onTap: ((Double, Double) -> Unit)? = null,
    photos: List<MapPhoto> = emptyList(),
    onPhotoTap: ((Int) -> Unit)? = null,
    /** Heatmap hexagons: corners and a fill colour each. Drawn see-through so the map shows. */
    hexes: List<Pair<List<Pair<Double, Double>>, Long>> = emptyList(),
    /** What the map is showing, such as the day. Once you've moved the map it only zooms to fit again when this changes. */
    fitKey: Any? = null,
) {
    val moved = remember { booleanArrayOf(false) }
    val lastKey = remember { arrayOf(fitKey) }
    val tapHolder = remember { arrayOfNulls<((Double, Double) -> Unit)>(1) }
    tapHolder[0] = onTap
    val photoTap = remember { arrayOfNulls<((Int) -> Unit)>(1) }
    photoTap[0] = onPhotoTap
    val fitted = remember { booleanArrayOf(false) }
    val listening = remember { booleanArrayOf(false) }
    val dark = Looks.dark
    val drawn = remember { arrayOf(if (dark) DARK_STYLE else LIGHT_STYLE) }
    val asked = remember { arrayOf(drawn[0]) }
    val redraw = remember { arrayOfNulls<(Style) -> Unit>(1) }
    val context = LocalContext.current
    val mapView = remember { MapView(context).apply { onCreate(Bundle()) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        mapView.onStart(); mapView.onResume()
        onDispose {
            lifecycle.removeObserver(obs)
            mapView.onPause(); mapView.onStop(); mapView.onDestroy()
        }
    }
    remember(mapView) {
        // The light map is better than none.
        mapView.addOnDidFailLoadingMapListener {
            if (drawn[0] == DARK_STYLE) { drawn[0] = LIGHT_STYLE; mapView.getMapAsync { map -> map.setStyle(Style.Builder().fromUri(LIGHT_STYLE)) { s -> redraw[0]?.invoke(s) } } }
        }
        mapView.getMapAsync { map ->
            map.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) moved[0] = true
            }
        }
    }
    AndroidView(factory = { mapView }, modifier = modifier, update = { view ->
        if (lastKey[0] != fitKey) { lastKey[0] = fitKey; moved[0] = false }
        view.getMapAsync { map ->
            map.uiSettings.isRotateGesturesEnabled = false
            map.uiSettings.isScrollGesturesEnabled = interactive
            map.uiSettings.isZoomGesturesEnabled = interactive
            map.uiSettings.isAttributionEnabled = true
            if ((onTap != null || onPhotoTap != null) && !listening[0]) {
                listening[0] = true
                map.addOnMapClickListener { ll ->
                    val hit = photoTap[0]?.let { map.queryRenderedFeatures(map.projection.toScreenLocation(ll), "photo-icons").firstOrNull() }
                    val i = hit?.getNumberProperty("i")?.toInt()
                    if (i != null) { photoTap[0]?.invoke(i); true }
                    else { tapHolder[0]?.invoke(ll.latitude, ll.longitude); tapHolder[0] != null }
                }
            }
            // While drawing, keep the view where you put it instead of re-zooming on every tap.
            val fit = if (onTap == null) !moved[0] else !fitted[0]
            val style = map.style
            fun show(s: Style) { draw(map, s, listOf(route to 0xFF1F9A8AL) + routes, pins, area, fit, photos, hexes, dark = drawn[0] == DARK_STYLE); fitted[0] = true }
            redraw[0] = ::show
            val wanted = if (dark) DARK_STYLE else LIGHT_STYLE
            if (wanted != asked[0]) { asked[0] = wanted; drawn[0] = wanted; map.setStyle(Style.Builder().fromUri(wanted)) { show(it) } }
            else if (style != null && style.isFullyLoaded) show(style)
            else map.setStyle(Style.Builder().fromUri(drawn[0])) { show(it) }
        }
    })
}

/** The dark map as it comes has black streets on black. These make its streets, water and names easy to see. */
private fun brighten(style: Style) {
    fun fill(color: String, vararg ids: String) = ids.forEach { style.getLayer(it)?.setProperties(PropertyFactory.fillColor(color)) }
    fun line(color: String, vararg ids: String) = ids.forEach { style.getLayer(it)?.setProperties(PropertyFactory.lineColor(color)) }
    style.getLayer("background")?.setProperties(PropertyFactory.backgroundColor("#17191D"))
    fill("#22303F", "water"); line("#22303F", "waterway")
    fill("#1B251F", "landcover_wood", "landuse_park"); fill("#1B1D22", "landuse_residential")
    style.getLayer("building")?.setProperties(PropertyFactory.fillColor("#212429"), PropertyFactory.fillOutlineColor("#2C3036"))
    fill("#17191D", "road_area_pier"); line("#17191D", "road_pier")
    line("#30343B", "highway_path"); line("#363B43", "highway_minor")
    line("#474D57", "highway_major_inner", "highway_major_subtle"); line("#565D69", "highway_motorway_inner", "highway_motorway_subtle")
    line("#3F444D", "railway", "railway_minor", "railway_transit")
    style.layers.filter { it is SymbolLayer && "oneway" !in it.id }.forEach { it.setProperties(PropertyFactory.textColor("#A3A9B3"), PropertyFactory.textHaloColor("#17191D")) }
}

private fun draw(map: MapLibreMap, style: Style, lines: List<Pair<List<Pair<Double, Double>>, Long>>, pins: List<MapPin>, area: List<Pair<Double, Double>>?, fit: Boolean, photos: List<MapPhoto> = emptyList(), hexes: List<Pair<List<Pair<Double, Double>>, Long>> = emptyList(), dark: Boolean = false) {
    if (dark && style.getSource("hex") == null) brighten(style)
    fun css(argb: Long) = String.format("#%06X", (if (dark) DarkColors.of(argb) else argb) and 0xFFFFFF)
    val hexJson = """{"type":"FeatureCollection","features":[${hexes.joinToString(",") { (corners, color) ->
        val ring = (corners + corners.first()).joinToString(",") { "[${it.second},${it.first}]" }
        """{"type":"Feature","geometry":{"type":"Polygon","coordinates":[[$ring]]},"properties":{"c":"${String.format("#%06X", color and 0xFFFFFF)}"}}"""
    }}]}"""
    (style.getSourceAs<GeoJsonSource>("hex"))?.setGeoJson(hexJson) ?: run {
        style.addSource(GeoJsonSource("hex", hexJson))
        style.addLayer(FillLayer("hex-fill", "hex").withProperties(PropertyFactory.fillColor(Expression.get("c")), PropertyFactory.fillOpacity(0.5f)))
        style.addLayer(LineLayer("hex-line", "hex").withProperties(PropertyFactory.lineColor(Expression.get("c")), PropertyFactory.lineWidth(0.8f), PropertyFactory.lineOpacity(0.6f)))
    }
    photos.forEachIndexed { i, p -> style.addImage("ph$i", p.badge) }
    val photoJson = """{"type":"FeatureCollection","features":[${photos.mapIndexed { i, p ->
        """{"type":"Feature","geometry":{"type":"Point","coordinates":[${p.lon},${p.lat}]},"properties":{"img":"ph$i","i":$i}}"""
    }.joinToString(",")}]}"""
    val ring = area.orEmpty().let { if (it.size >= 3) it + it.first() else it }
    val areaJson = when {
        ring.size >= 4 -> """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Polygon","coordinates":[[${ring.joinToString(",") { "[${it.second},${it.first}]" }}]]},"properties":{}}]}"""
        ring.size >= 2 -> """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"LineString","coordinates":[${ring.joinToString(",") { "[${it.second},${it.first}]" }}]},"properties":{}}]}"""
        else -> """{"type":"FeatureCollection","features":[]}"""
    }
    (style.getSourceAs<GeoJsonSource>("area"))?.setGeoJson(areaJson) ?: run {
        style.addSource(GeoJsonSource("area", areaJson))
        style.addLayer(FillLayer("area-fill", "area").withProperties(PropertyFactory.fillColor("#E07A2E"), PropertyFactory.fillOpacity(0.18f)))
        style.addLayer(LineLayer("area-line", "area").withProperties(PropertyFactory.lineColor("#E07A2E"), PropertyFactory.lineWidth(3f)))
    }
    val route = lines.flatMap { it.first }
    val line = lines.filter { it.first.size >= 2 }.joinToString(",") { (pts, color) ->
        val hex = css(color)
        """{"type":"Feature","geometry":{"type":"LineString","coordinates":[${pts.joinToString(",") { "[${it.second},${it.first}]" }}]},"properties":{"c":"$hex"}}"""
    }
    val points = pins.joinToString(",") { p ->
        val hex = css(p.colorArgb)
        """{"type":"Feature","geometry":{"type":"Point","coordinates":[${p.lon},${p.lat}]},"properties":{"c":"$hex","h":${p.highlight},"t":${JSONObject.quote(p.label.orEmpty())}}}"""
    }
    val routeJson = """{"type":"FeatureCollection","features":[$line]}"""
    val pinJson = """{"type":"FeatureCollection","features":[$points]}"""

    (style.getSourceAs<GeoJsonSource>("route"))?.setGeoJson(routeJson) ?: run {
        style.addSource(GeoJsonSource("route", routeJson))
        style.addLayer(LineLayer("route-line", "route").withProperties(
            PropertyFactory.lineColor(Expression.get("c")), PropertyFactory.lineWidth(4f), PropertyFactory.lineOpacity(0.85f),
        ))
    }
    (style.getSourceAs<GeoJsonSource>("pins"))?.setGeoJson(pinJson) ?: run {
        style.addSource(GeoJsonSource("pins", pinJson))
        style.addLayer(CircleLayer("pin-dots", "pins").withProperties(
            PropertyFactory.circleColor(Expression.get("c")),
            PropertyFactory.circleRadius(Expression.switchCase(Expression.get("h"), Expression.literal(11f), Expression.literal(8f))),
            PropertyFactory.circleStrokeColor("#FFFFFF"),
            PropertyFactory.circleStrokeWidth(3f),
        ))
        style.addLayer(SymbolLayer("pin-labels", "pins").withProperties(
            PropertyFactory.textField(Expression.get("t")),
            // One the map's own style uses, or nothing would be drawn.
            PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
            PropertyFactory.textSize(13f), PropertyFactory.textColor(if (dark) "#FFFFFF" else "#1A1A1A"),
            PropertyFactory.textHaloColor(if (dark) "#111216" else "#FFFFFF"), PropertyFactory.textHaloWidth(1.5f),
            PropertyFactory.textAnchor("top"), PropertyFactory.textOffset(arrayOf(0f, 0.8f)),
        ))
    }

    (style.getSourceAs<GeoJsonSource>("photos"))?.setGeoJson(photoJson) ?: run {
        style.addSource(GeoJsonSource("photos", photoJson))
        style.addLayer(SymbolLayer("photo-icons", "photos").withProperties(
            PropertyFactory.iconImage(Expression.get("img")), PropertyFactory.iconAllowOverlap(true), PropertyFactory.iconIgnorePlacement(true),
            PropertyFactory.iconSize(0.75f),
        ))
    }
    if (!fit) return
    val all = route.map { LatLng(it.first, it.second) } + pins.map { LatLng(it.lat, it.lon) } + area.orEmpty().map { LatLng(it.first, it.second) } +
        hexes.map { h -> LatLng(h.first[0].first, h.first[0].second) }
    when {
        all.isEmpty() -> {}
        all.size == 1 || all.all { it.distanceTo(all.first()) < 50 } ->
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(all.first(), 15.5))
        else -> map.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().includes(all).build(), 60))
    }
}
