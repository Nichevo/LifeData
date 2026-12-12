package app.lifedata.ui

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
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.expressions.Expression

/** A pin on the map: a visit or place, drawn as a coloured dot. */
data class MapPin(val lat: Double, val lon: Double, val colorArgb: Long, val highlight: Boolean = false)

private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"

/**
 * OpenStreetMap-based map (OpenFreeMap tiles: free, no key). Shows the route as a line
 * and visits as coloured dots, and zooms to fit them.
 */
@Composable
fun DayMap(route: List<Pair<Double, Double>>, pins: List<MapPin>, modifier: Modifier = Modifier, interactive: Boolean = true) {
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
    AndroidView(factory = { mapView }, modifier = modifier, update = { view ->
        view.getMapAsync { map ->
            map.uiSettings.isRotateGesturesEnabled = false
            map.uiSettings.isScrollGesturesEnabled = interactive
            map.uiSettings.isZoomGesturesEnabled = interactive
            map.uiSettings.isAttributionEnabled = true
            val style = map.style
            if (style != null && style.isFullyLoaded) draw(map, style, route, pins)
            else map.setStyle(Style.Builder().fromUri(STYLE_URL)) { s -> draw(map, s, route, pins) }
        }
    })
}

private fun draw(map: MapLibreMap, style: Style, route: List<Pair<Double, Double>>, pins: List<MapPin>) {
    val line = if (route.size >= 2) {
        """{"type":"Feature","geometry":{"type":"LineString","coordinates":[${route.joinToString(",") { "[${it.second},${it.first}]" }}]},"properties":{}}"""
    } else null
    val points = pins.joinToString(",") { p ->
        val hex = String.format("#%06X", p.colorArgb and 0xFFFFFF)
        """{"type":"Feature","geometry":{"type":"Point","coordinates":[${p.lon},${p.lat}]},"properties":{"c":"$hex","h":${p.highlight}}}"""
    }
    val routeJson = """{"type":"FeatureCollection","features":[${line ?: ""}]}"""
    val pinJson = """{"type":"FeatureCollection","features":[$points]}"""

    (style.getSourceAs<GeoJsonSource>("route"))?.setGeoJson(routeJson) ?: run {
        style.addSource(GeoJsonSource("route", routeJson))
        style.addLayer(LineLayer("route-line", "route").withProperties(
            PropertyFactory.lineColor("#1F9A8A"), PropertyFactory.lineWidth(4f), PropertyFactory.lineOpacity(0.85f),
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
    }

    val all = route.map { LatLng(it.first, it.second) } + pins.map { LatLng(it.lat, it.lon) }
    when {
        all.isEmpty() -> {}
        all.size == 1 || all.all { it.distanceTo(all.first()) < 50 } ->
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(all.first(), 15.5))
        else -> map.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().includes(all).build(), 60))
    }
}
