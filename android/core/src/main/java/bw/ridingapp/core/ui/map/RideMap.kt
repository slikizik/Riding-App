package bw.ridingapp.core.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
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
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.maplibre.android.geometry.LatLng as MlLatLng

/** Map on/off switch: off in builds without a map style, and in screen tests (no native map there) */
object MapConfig {
    /** Set by the app at start-up */
    var styleUrl: String = ""
    /** Off in screen tests (the native map can't run there) */
    var enabled: Boolean = true
        get() = field && styleUrl.isNotBlank()
}

/** A dot on the map: pickup, drop-off, driver or the rider's own position */
data class MapMarker(val id: String, val point: LatLng, val color: String, val radius: Float = 9f)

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

/**
 * OpenStreetMap-based map (MapLibre + OpenFreeMap tiles): free, no API key.
 * [onCameraIdle] fires when the map stops moving, with the point at its centre.
 */
@Composable
fun RideMap(
    controller: MapController,
    markers: List<MapMarker>,
    onCameraIdle: (LatLng) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val idle by rememberUpdatedState(onCameraIdle)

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

    DisposableEffect(mapView) {
        mapView.getMapAsync { map ->
            map.uiSettings.apply {
                isRotateGesturesEnabled = false
                isTiltGesturesEnabled = false
                isCompassEnabled = false
            }
            map.cameraPosition = CameraPosition.Builder()
                .target(Places.GABORONE.toMl())
                .zoom(14.0)
                .build()
            map.addOnCameraIdleListener {
                map.cameraPosition.target?.let { idle(LatLng(it.latitude, it.longitude)) }
            }
            map.setStyle(Style.Builder().fromUri(MapConfig.styleUrl)) { style ->
                style.addSource(GeoJsonSource(SOURCE))
                style.addLayer(
                    CircleLayer("$SOURCE-layer", SOURCE).withProperties(
                        PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
                        PropertyFactory.circleRadius(Expression.get("radius")),
                        PropertyFactory.circleStrokeColor("#FFFFFF"),
                        PropertyFactory.circleStrokeWidth(3f),
                    ),
                )
                controller.map = map
                controller.ready = true
            }
        }
        onDispose {}
    }

    LaunchedEffect(markers, controller.ready) {
        if (!controller.ready) return@LaunchedEffect
        val features = markers.map { m ->
            Feature.fromGeometry(Point.fromLngLat(m.point.longitude, m.point.latitude)).apply {
                addStringProperty("id", m.id)
                addStringProperty("color", m.color)
                addNumberProperty("radius", m.radius)
            }
        }
        controller.map?.style?.getSourceAs<GeoJsonSource>(SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}
