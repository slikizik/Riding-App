package bw.ridingapp.core.util

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    /** Straight-line distance in metres */
    fun distanceM(a: LatLng, b: LatLng): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(b.latitude - a.latitude)
        val dLng = Math.toRadians(b.longitude - a.longitude)
        val h = sin(dLat / 2).let { it * it } +
            cos(Math.toRadians(a.latitude)) * cos(Math.toRadians(b.latitude)) * sin(dLng / 2).let { it * it }
        return 2 * r * asin(sqrt(h))
    }

    /** Compass direction from a to b, 0-360 degrees (0 = north, 90 = east) */
    fun bearing(a: LatLng, b: LatLng): Float {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLng = Math.toRadians(b.longitude - a.longitude)
        val y = sin(dLng) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
        return ((Math.toDegrees(atan2(y, x)) + 360) % 360).toFloat()
    }
}

/**
 * Keeps a car's heading: uses the phone's reported heading when there is one, otherwise the
 * direction of travel between positions (ignoring jitter under a few metres).
 */
class HeadingTracker {
    private var last: LatLng? = null
    var bearing: Float? = null
        private set

    fun update(position: LatLng, reportedHeading: Double? = null): Float? {
        val prev = last
        when {
            reportedHeading != null -> { bearing = reportedHeading.toFloat(); last = position }
            prev == null -> last = position
            Geo.distanceM(prev, position) >= 4 -> { bearing = Geo.bearing(prev, position); last = position }
        }
        return bearing
    }

    fun reset() { last = null; bearing = null }
}
