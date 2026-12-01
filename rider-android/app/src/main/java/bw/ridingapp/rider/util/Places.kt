package bw.ridingapp.rider.util

import android.annotation.SuppressLint
import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.location.LocationManager
import android.os.Build
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

data class Place(val latLng: LatLng, val name: String, val detail: String? = null)

/** Location and address lookup used by the home screen (swapped for a fake in UI tests) */
interface PlaceSearch {
    suspend fun currentLocation(): LatLng?
    suspend fun search(query: String): List<Place>
    suspend fun describe(point: LatLng): String?
}

/**
 * GPS position and address lookup. Uses the phone's built-in geocoder, which is free and
 * needs no API key. Searches are limited to Botswana.
 */
class Places(private val context: Context) : PlaceSearch {
    private val geocoder = Geocoder(context, Locale.ENGLISH)
    private val fused = LocationServices.getFusedLocationProviderClient(context)

    companion object {
        val GABORONE = LatLng(-24.6545, 25.9086)
        // Bounding box around Botswana
        private const val SOUTH = -27.0; private const val WEST = 19.9
        private const val NORTH = -17.7; private const val EAST = 29.4
    }

    /** Current position, or null if location is off / permission missing / no fix in time */
    @SuppressLint("MissingPermission")
    override suspend fun currentLocation(): LatLng? {
        val fromPlay = runCatching {
            withTimeoutOrNull(8_000) {
                fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null).await()
                    ?: fused.lastLocation.await()
            }
        }.getOrNull()
        // Phones without Google Play services (e.g. some Huawei models): ask Android directly
        val loc = fromPlay ?: runCatching {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .mapNotNull { lm.getLastKnownLocation(it) }
                .maxByOrNull { it.time }
        }.getOrNull()
        return loc?.let { LatLng(it.latitude, it.longitude) }
    }

    override suspend fun search(query: String): List<Place> {
        if (query.isBlank() || !Geocoder.isPresent()) return emptyList()
        val results = geocode { cb ->
            if (Build.VERSION.SDK_INT >= 33) {
                geocoder.getFromLocationName(query, 8, SOUTH, WEST, NORTH, EAST) { cb(it) }
            } else {
                @Suppress("DEPRECATION")
                cb(geocoder.getFromLocationName(query, 8, SOUTH, WEST, NORTH, EAST) ?: emptyList())
            }
        }
        return results.map { it.toPlace() }.distinctBy { it.name + it.detail }
    }

    /** A readable name for a point, e.g. "Plot 1234, Nelson Mandela Dr" */
    override suspend fun describe(point: LatLng): String? {
        if (!Geocoder.isPresent()) return null
        val results = geocode { cb ->
            if (Build.VERSION.SDK_INT >= 33) {
                geocoder.getFromLocation(point.latitude, point.longitude, 1) { cb(it) }
            } else {
                @Suppress("DEPRECATION")
                cb(geocoder.getFromLocation(point.latitude, point.longitude, 1) ?: emptyList())
            }
        }
        return results.firstOrNull()?.toPlace()?.name
    }

    private suspend fun geocode(call: ((List<Address>) -> Unit) -> Unit): List<Address> =
        withContext(Dispatchers.IO) {
            withTimeoutOrNull(8_000) {
                suspendCancellableCoroutine { cont ->
                    try {
                        call { if (cont.isActive) cont.resume(it) }
                    } catch (e: Exception) {
                        if (cont.isActive) cont.resume(emptyList())
                    }
                }
            } ?: emptyList()
        }

    private fun Address.toPlace(): Place {
        val street = listOfNotNull(subThoroughfare, thoroughfare).joinToString(" ").ifBlank { null }
        val name = featureName?.takeIf { it != subThoroughfare && it.any(Char::isLetter) }
            ?: street ?: getAddressLine(0)?.substringBefore(",") ?: "Selected place"
        val detail = listOfNotNull(subLocality, locality).distinct().joinToString(", ").ifBlank { null }
        return Place(LatLng(latitude, longitude), name, detail)
    }
}
