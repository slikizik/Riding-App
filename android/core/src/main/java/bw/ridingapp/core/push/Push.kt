package bw.ridingapp.core.push

import android.content.Context
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import bw.ridingapp.core.data.ApiClient
import bw.ridingapp.core.data.Ok
import bw.ridingapp.core.data.apiCall
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.Serializable
import retrofit2.http.Body
import retrofit2.http.HTTP
import retrofit2.http.POST

@Serializable data class PushTokenRequest(val token: String, val app: String)
@Serializable data class PushTokenDelete(val token: String)

interface PushApi {
    @POST("v1/me/push-token") suspend fun register(@Body body: PushTokenRequest): Ok
    @HTTP(method = "DELETE", path = "v1/me/push-token", hasBody = true) suspend fun unregister(@Body body: PushTokenDelete): Ok
}

/** Firebase project values, read from google-services.json at build time */
data class FirebaseConfig(val appId: String, val apiKey: String, val projectId: String, val senderId: String) {
    val complete get() = listOf(appId, apiKey, projectId, senderId).all { it.isNotBlank() }
}

/**
 * Push notifications (Firebase Cloud Messaging). They reach the phone when the app is closed;
 * while it's open the live connection already shows everything, so pushes are ignored then.
 */
object Push {
    private const val TAG = "Push"
    var enabled = false
        private set

    /** Starts Firebase if this build has a Firebase config; otherwise push stays off */
    fun init(context: Context, config: FirebaseConfig) {
        if (!config.complete) return
        try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(
                    context,
                    FirebaseOptions.Builder()
                        .setApplicationId(config.appId)
                        .setApiKey(config.apiKey)
                        .setProjectId(config.projectId)
                        .setGcmSenderId(config.senderId)
                        .build(),
                )
            }
            enabled = true
        } catch (e: Exception) {
            Log.w(TAG, "Firebase could not start; push notifications are off", e)
        }
    }

    /** Tells the server how to reach this phone. Call after sign-in and when Firebase issues a new token. */
    suspend fun register(client: ApiClient, app: String, token: String? = null) {
        if (!enabled) return
        try {
            val t = token ?: FirebaseMessaging.getInstance().token.await()
            apiCall { client.service(PushApi::class.java).register(PushTokenRequest(t, app)) }
        } catch (e: Exception) {
            Log.w(TAG, "Could not register for push", e)
        }
    }

    /** Before signing out: stop notifications for this account on this phone */
    suspend fun unregister(client: ApiClient) {
        if (!enabled) return
        try {
            val t = FirebaseMessaging.getInstance().token.await()
            apiCall { client.service(PushApi::class.java).unregister(PushTokenDelete(t)) }
            FirebaseMessaging.getInstance().deleteToken().await()
        } catch (e: Exception) {
            Log.w(TAG, "Could not unregister from push", e)
        }
    }

    /** True while one of the app's screens is visible */
    fun appInForeground(): Boolean =
        ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
}
