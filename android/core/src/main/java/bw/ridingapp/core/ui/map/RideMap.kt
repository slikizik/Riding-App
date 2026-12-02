package bw.ridingapp.core.ui.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import bw.ridingapp.core.ui.theme.Ride
import bw.ridingapp.core.ui.theme.toHex
import bw.ridingapp.core.util.LatLng
import bw.ridingapp.core.util.Places
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.android.geometry.LatLng as MlLatLng

/** Map settings, set by the app at start-up */
object MapConfig {
    /** Map style for light themes */
    var styleUrl: String = ""
    /** Map style for the dark theme (falls back to [styleUrl]) */
    var darkStyleUrl: String = ""
    /** Off in screen tests (the native map can't run there) */
    var enabled: Boolean = true
        get() = field && styleUrl.isNotBlank()

    fun styleFor(dark: Boolean) = if (dark && darkStyleUrl.isNotBlank()) darkStyleUrl else styleUrl
}

/**
 * Something on the map: a coloured dot (pickup, drop-off, own position), or with [car] a
 * car seen from above, turned to [bearing] degrees (0 = north).
 */
data class MapMarker(
    val id: String,
    val point: LatLng,
    val color: String,
    val radius: Float = 9f,
    val car: Boolean = false,
    val bearing: Float? = null,
)

/** Lets the screen move the camera once the map is ready */
class MapController {
    internal var map: MapLibreMap? = null
    var ready by mutableStateOf(false)
        internal set

    fun moveTo(point: LatLng, zoom: Double = 16.0) {
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(point.toMl(), zoom), 500)
    }

    /** Shows all points, with room around them */
    fun fit(points: List<LatLng>, paddingPx: Int) {
        val m = map ?: return
        when (points.size) {
            0 -> return
            1 -> moveTo(points[0])
            else -> {
                val bounds = LatLngBounds.Builder().apply { points.forEach { include(it.toMl()) } }.build()
                m.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, paddingPx), 600)
            }
        }
    }
}

private fun LatLng.toMl() = MlLatLng(latitude, longitude)

private const val SOURCE = "markers"
private const val ROUTE = "route"
private const val CAR_IMAGE = "car"

/** A small car seen from above, pointing up, in the theme's accent colour */
internal fun carBitmap(density: Float, body: Int = android.graphics.Color.parseColor("#B4441E")): Bitmap {
    val w = (22 * density).toInt()
    val h = (44 * density).toInt()
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val r = 6 * density
    val inset = 1.5f * density
    // Body with a white outline so it shows on any map colour
    p.color = android.graphics.Color.WHITE
    c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r + inset, r + inset, p)
    p.color = body
    c.drawRoundRect(RectF(inset, inset, w - inset, h - inset), r, r, p)
    // Windscreen (front, at the top) and rear window
    p.color = android.graphics.Color.parseColor("#DDEFFA")
    c.drawRoundRect(RectF(w * 0.18f, h * 0.22f, w * 0.82f, h * 0.38f), 3 * density, 3 * density, p)
    p.color = android.graphics.Color.parseColor("#B9DDF2")
    c.drawRoundRect(RectF(w * 0.22f, h * 0.70f, w * 0.78f, h * 0.82f), 3 * density, 3 * density, p)
    // Headlights
    p.color = android.graphics.Color.parseColor("#FFE082")
    c.drawCircle(w * 0.3f, h * 0.1f, 1.8f * density, p)
    c.drawCircle(w * 0.7f, h * 0.1f, 1.8f * density, p)
    return bmp
}

/** Adds our sources and layers to a freshly loaded style */
private fun installLayers(style: Style, density: Float, accent: Color) {
    style.addImage(CAR_IMAGE, carBitmap(density, accent.toArgb()))
    style.addSource(GeoJsonSource(ROUTE))
    style.addLayer(
        LineLayer("$ROUTE-layer", ROUTE).withProperties(
            PropertyFactory.lineColor(accent.toHex()),
            PropertyFactory.lineWidth(5f),
            PropertyFactory.lineOpacity(0.85f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ),
    )
    style.addSource(GeoJsonSource(SOURCE))
    style.addLayer(
        CircleLayer("$SOURCE-layer", SOURCE)
            .withFilter(Expression.eq(Expression.get("car"), Expression.literal(false)))
            .withProperties(
                PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
                PropertyFactory.circleRadius(Expression.get("radius")),
                PropertyFactory.circleStrokeColor("#FFFFFF"),
                PropertyFactory.circleStrokeWidth(3f),
            ),
    )
    style.addLayer(
        SymbolLayer("$SOURCE-cars", SOURCE)
            .withFilter(Expression.eq(Expression.get("car"), Expression.literal(true)))
            .withProperties(
                PropertyFactory.iconImage(CAR_IMAGE),
                PropertyFactory.iconRotate(Expression.get("bearing")),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ),
    )
}

/**
 * OpenStreetMap-based map (MapLibre + OpenFreeMap tiles): free, no API key. Follows the app
 * theme: the car and route in its accent colour, a dark map for the dark theme.
 * [onCameraIdle] fires when the map stops moving, with the point at its centre.
 */
@Composable
fun RideMap(
    controller: MapController,
    markers: List<MapMarker>,
    onCameraIdle: (LatLng) -> Unit,
    modifier: Modifier = Modifier,
    /** Road to follow, drawn as a line under the markers */
    route: List<LatLng>? = null,
    accent: Color = Ride.colors.accent,
    dark: Boolean = Ride.colors.dark,
) {
    val context = LocalContext.current
    val density = context.resources.displayMetrics.density
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val idle by rememberUpdatedState(onCameraIdle)
    val currentAccent by rememberUpdatedState(accent)
    var loadedStyle by remember { mutableStateOf<String?>(null) }

    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply { onCreate(null) }
    }

    DisposableEffect(lifecycle, mapView) {
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> { mapView.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> { mapView.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (resumed) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
            controller.map = null
            controller.ready = false
        }
    }

    // First load, and a new map style when switching between light and dark themes
    val wantedStyle = MapConfig.styleFor(dark)
    LaunchedEffect(wantedStyle) {
        if (loadedStyle == wantedStyle) return@LaunchedEffect
        mapView.getMapAsync { map ->
            if (controller.map == null) {
                map.uiSettings.apply {
                    isRotateGesturesEnabled = false
                    isTiltGesturesEnabled = false
                    isCompassEnabled = false
                }
                map.cameraPosition = CameraPosition.Builder().target(Places.GABORONE.toMl()).zoom(14.0).build()
                map.addOnCameraIdleListener {
                    map.cameraPosition.target?.let { idle(LatLng(it.latitude, it.longitude)) }
                }
            }
            controller.ready = false
            map.setStyle(Style.Builder().fromUri(wantedStyle)) { style ->
                installLayers(style, density, currentAccent)
                loadedStyle = wantedStyle
                controller.map = map
                controller.ready = true
            }
        }
    }

    // Theme colour changed: repaint the car and the route
    LaunchedEffect(accent, controller.ready) {
        if (!controller.ready) return@LaunchedEffect
        val style = controller.map?.style ?: return@LaunchedEffect
        style.addImage(CAR_IMAGE, carBitmap(density, accent.toArgb()))
        (style.getLayer("$ROUTE-layer") as? LineLayer)?.setProperties(PropertyFactory.lineColor(accent.toHex()))
    }

    LaunchedEffect(markers, controller.ready) {
        if (!controller.ready) return@LaunchedEffect
        val features = markers.map { m ->
            Feature.fromGeometry(Point.fromLngLat(m.point.longitude, m.point.latitude)).apply {
                addStringProperty("id", m.id)
                addStringProperty("color", m.color)
                addNumberProperty("radius", m.radius)
                addBooleanProperty("car", m.car)
                addNumberProperty("bearing", m.bearing ?: 0f)
            }
        }
        controller.map?.style?.getSourceAs<GeoJsonSource>(SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    LaunchedEffect(route, controller.ready) {
        if (!controller.ready) return@LaunchedEffect
        val source = controller.map?.style?.getSourceAs<GeoJsonSource>(ROUTE) ?: return@LaunchedEffect
        if (route == null || route.size < 2) {
            source.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        } else {
            source.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(route.map { Point.fromLngLat(it.longitude, it.latitude) })))
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}
