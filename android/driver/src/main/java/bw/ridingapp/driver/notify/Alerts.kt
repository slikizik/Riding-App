package bw.ridingapp.driver.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import bw.ridingapp.core.data.Offer
import bw.ridingapp.core.util.Format
import bw.ridingapp.driver.R
import bw.ridingapp.driver.ui.MainActivity

/** Notifications: the permanent "You're online" one, and loud ride-request alerts */
object Alerts {
    const val CHANNEL_ONLINE = "online"
    const val CHANNEL_OFFERS = "ride_requests"
    const val ONLINE_NOTIFICATION_ID = 1
    private const val OFFER_NOTIFICATION_ID = 2

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ONLINE, "While online", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while you're online and sharing your location"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_OFFERS, "Ride requests", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "A rider near you wants a ride"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 400, 200, 400, 200, 400)
            },
        )
    }

    /** Sound, vibration and a pop-up so the driver notices even with the app in the background */
    fun showOffer(context: Context, offer: Offer) {
        if (!canNotify(context)) return
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_OFFERS)
            .setSmallIcon(R.drawable.ic_stat_car)
            .setContentTitle("New ride request · ${Format.money(offer.fare, offer.currency)}")
            .setContentText("Pickup ${Format.distance(offer.distanceToPickupM)} away: ${offer.pickup.address ?: "see app"}")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true)
            .setTimeoutAfter(offer.expiresInSeconds * 1000L)
            .setContentIntent(open)
            .build()
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(context).notify(OFFER_NOTIFICATION_ID, n)
    }

    fun clearOffer(context: Context) {
        NotificationManagerCompat.from(context).cancel(OFFER_NOTIFICATION_ID)
    }

    private fun canNotify(context: Context) =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
}
