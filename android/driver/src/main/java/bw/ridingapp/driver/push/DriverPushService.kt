package bw.ridingapp.driver.push

import android.content.Context
import bw.ridingapp.core.push.Push
import bw.ridingapp.driver.DriverApp
import bw.ridingapp.driver.notify.Alerts
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Reaches the driver when Android has closed the app: ride requests (loud), withdrawn requests
 * (remove the alert), and a rider cancelling. Opening the notification shows the request in the app.
 */
class DriverPushService : FirebaseMessagingService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        val c = (application as DriverApp).container
        if (c.session.isSignedIn) scope.launch { Push.register(c.client, "driver", token) }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        handle(this, message.data, Push.appInForeground())
    }

    companion object {
        fun handle(context: Context, data: Map<String, String>, inForeground: Boolean) {
            when (data["type"]) {
                // Remove a stale request alert even if the app is open
                "offer_revoked" -> Alerts.clearOffer(context)
                "ride_offer" -> if (!inForeground) {
                    Alerts.showOfferText(
                        context,
                        title = data["title"] ?: "New ride request",
                        body = data["body"].orEmpty(),
                        timeoutMs = (data["expiresInSeconds"]?.toLongOrNull() ?: 15) * 1000,
                    )
                }
                "ride_update" -> if (!inForeground) Alerts.showTripUpdate(context, data["title"] ?: return, data["body"].orEmpty())
            }
        }
    }
}
