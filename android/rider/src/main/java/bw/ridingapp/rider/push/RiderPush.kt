package bw.ridingapp.rider.push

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
import bw.ridingapp.core.push.Push
import bw.ridingapp.rider.R
import bw.ridingapp.rider.RiderApp
import bw.ridingapp.rider.ui.MainActivity
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Trip notifications for when the app is closed: driver on the way, arrived, trip done, ... */
object TripAlerts {
    const val CHANNEL = "trip_updates"
    private const val NOTIFICATION_ID = 10

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Trip updates", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Your driver is on the way, has arrived, and when your trip ends"
            },
        )
    }

    fun show(context: Context, title: String, body: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_pin)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, n)
    }
}

class RiderPushService : FirebaseMessagingService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        val c = (application as RiderApp).container
        if (c.session.isSignedIn) scope.launch { Push.register(c.client, "rider", token) }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        handle(this, message.data, Push.appInForeground())
    }

    companion object {
        /** While the app is open, the live connection already shows the change */
        fun handle(context: Context, data: Map<String, String>, inForeground: Boolean) {
            if (inForeground || data["type"] != "ride_update") return
            TripAlerts.show(context, data["title"] ?: return, data["body"].orEmpty())
        }
    }
}
