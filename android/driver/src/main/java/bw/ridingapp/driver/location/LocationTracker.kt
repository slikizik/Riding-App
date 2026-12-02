package bw.ridingapp.driver.location

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import bw.ridingapp.core.data.ApiClient
import bw.ridingapp.core.data.LocationUpdate
import bw.ridingapp.core.data.Realtime
import bw.ridingapp.core.data.apiCall
import bw.ridingapp.core.util.LatLng
import bw.ridingapp.driver.data.driver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Follows the driver's position and reports it to the server while they're working */
interface LocationTracker {
    val location: StateFlow<LatLng?>
    /** Start following and reporting (call only with location permission granted) */
    fun start()
    fun stop()
}

/**
 * Real tracker: runs [DriverLocationService] (a foreground service, so positions keep flowing
 * while the driver uses a navigation app) and sends each position over the live connection,
 * or over HTTP when that's down.
 */
class AndroidLocationTracker(
    private val context: Context,
    private val realtime: Realtime,
    private val client: ApiClient,
) : LocationTracker {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _location = MutableStateFlow<LatLng?>(null)
    override val location: StateFlow<LatLng?> = _location

    override fun start() {
        ContextCompat.startForegroundService(context, Intent(context, DriverLocationService::class.java))
    }

    override fun stop() {
        context.stopService(Intent(context, DriverLocationService::class.java))
    }

    /** Called by the service for every new position */
    fun onLocation(lat: Double, lng: Double, heading: Float?, speed: Float?) {
        _location.value = LatLng(lat, lng)
        val update = LocationUpdate(
            lat = lat,
            lng = lng,
            heading = heading?.takeIf { it in 0f..360f }?.toDouble(),
            speed = speed?.takeIf { it >= 0f }?.toDouble(),
        )
        scope.launch {
            if (!realtime.sendLocation(update)) {
                runCatching { apiCall { client.driver.location(update) } }
            }
        }
    }
}
