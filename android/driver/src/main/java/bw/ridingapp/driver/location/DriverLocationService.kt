package bw.ridingapp.driver.location

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import bw.ridingapp.driver.DriverApp
import bw.ridingapp.driver.R
import bw.ridingapp.driver.notify.Alerts
import bw.ridingapp.driver.ui.MainActivity
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * Runs while the driver is online or on a trip. Shows a permanent notification ("You're online")
 * as Android requires, and passes every position to the tracker every few seconds.
 */
class DriverLocationService : Service() {
    private val tracker get() = (application as DriverApp).container.tracker as? AndroidLocationTracker

    private var fusedCallback: LocationCallback? = null
    private var platformListener: LocationListener? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, Alerts.CHANNEL_ONLINE)
            .setSmallIcon(R.drawable.ic_stat_car)
            .setContentTitle("You're online")
            .setContentText("Sharing your location so riders nearby can find you")
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        try {
            ServiceCompat.startForeground(this, Alerts.ONLINE_NOTIFICATION_ID, notification, type)
        } catch (e: Exception) {
            // Location permission was taken away: nothing to do without it
            stopSelf()
            return START_NOT_STICKY
        }
        if (fusedCallback == null && platformListener == null) startUpdates()
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startUpdates() {
        val hasPlayServices = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(this) == ConnectionResult.SUCCESS
        if (hasPlayServices) {
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, INTERVAL_MS)
                .setMinUpdateIntervalMillis(INTERVAL_MS / 2)
                .build()
            val cb = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    result.lastLocation?.let(::report)
                }
            }
            LocationServices.getFusedLocationProviderClient(this).requestLocationUpdates(request, cb, Looper.getMainLooper())
            fusedCallback = cb
        } else {
            // Phones without Google Play services: use Android's own GPS
            val lm = getSystemService(LOCATION_SERVICE) as LocationManager
            val listener = LocationListener(::report)
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .filter { lm.isProviderEnabled(it) }
                .forEach { lm.requestLocationUpdates(it, INTERVAL_MS, 0f, listener, Looper.getMainLooper()) }
            platformListener = listener
        }
    }

    private fun report(loc: Location) {
        tracker?.onLocation(
            loc.latitude, loc.longitude,
            heading = if (loc.hasBearing()) loc.bearing else null,
            speed = if (loc.hasSpeed()) loc.speed else null,
        )
    }

    override fun onDestroy() {
        fusedCallback?.let { LocationServices.getFusedLocationProviderClient(this).removeLocationUpdates(it) }
        platformListener?.let { (getSystemService(LOCATION_SERVICE) as LocationManager).removeUpdates(it) }
        fusedCallback = null
        platformListener = null
        super.onDestroy()
    }

    companion object {
        const val INTERVAL_MS = 4_000L
    }
}
