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
    const val CHANNEL_TRIPS = "trip_updates"
    private const val TRIP_NOTIFICATION_ID = 3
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
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_TRIPS, "Trip updates", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "For example when a rider cancels"
            },
        )
    }

    /** Sound, vibration and a pop-up so the driver notices even with the app in the background */
    fun showOffer(context: Context, offer: Offer) = showOfferText(
        context,
        title = "New ride request · ${Format.money(offer.fare, offer.currency)}",
        body = "Pickup ${Format.distance(offer.distanceToPickupM)} away: ${offer.pickup.address ?: "see app"}",
        timeoutMs = offer.expiresInSeconds * 1000L,
    )

    /** Same alert from a push notification (app closed), which carries ready-made text */
    fun showOfferText(context: Context, title: String, body: String, timeoutMs: Long) {
        if (!canNotify(context)) return
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_OFFERS)
            .setSmallIcon(R.drawable.ic_stat_car)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true)
            .setTimeoutAfter(timeoutMs)
            .setContentIntent(open)
            .build()
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(context).notify(OFFER_NOTIFICATION_ID, n)
    }

    fun showTripUpdate(context: Context, title: String, body: String) {
        if (!canNotify(context)) return
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_TRIPS)
            .setSmallIcon(R.drawable.ic_stat_car)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(context).notify(TRIP_NOTIFICATION_ID, n)
    }

    fun clearOffer(context: Context) {
        NotificationManagerCompat.from(context).cancel(OFFER_NOTIFICATION_ID)
    }

    private fun canNotify(context: Context) =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
}
