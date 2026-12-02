package bw.ridingapp.core.data

import io.socket.client.IO
import io.socket.client.Socket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface RealtimeEvent {
    data class RideUpdated(val ride: Ride) : RealtimeEvent
    data class DriverMoved(val location: DriverLocation) : RealtimeEvent
    /** Driver app: a ride is being offered to this driver */
    data class OfferReceived(val offer: Offer) : RealtimeEvent
    /** Driver app: the offer is gone (expired, rider cancelled, ...) */
    data class OfferWithdrawn(val rideId: String, val reason: String) : RealtimeEvent
    /** Connected (or reconnected): anything may have been missed, so reload the active ride */
    data object Connected : RealtimeEvent
}

/**
 * Live connection to the server (Socket.IO). Delivers ride status changes and the driver's
 * position. Reconnects by itself; if the access token expired, refreshes it first.
 */
class Realtime(private val session: SessionStore, private val client: ApiClient) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var socket: Socket? = null

    private val _events = MutableSharedFlow<RealtimeEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<RealtimeEvent> = _events

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected

    @Synchronized
    fun connect() {
        if (socket != null) return
        val token = session.accessToken ?: return
        val opts = IO.Options.builder()
            .setTransports(arrayOf("websocket"))
            .setAuth(mapOf("token" to token))
            .setReconnection(true)
            .setReconnectionDelay(1_000)
            .setReconnectionDelayMax(10_000)
            .build()
        val s = IO.socket(session.serverUrl.trimEnd('/'), opts)

        s.on(Socket.EVENT_CONNECT) {
            _connected.value = true
            _events.tryEmit(RealtimeEvent.Connected)
        }
        s.on(Socket.EVENT_DISCONNECT) { _connected.value = false }
        s.on(Socket.EVENT_CONNECT_ERROR) { args ->
            _connected.value = false
            val msg = (args.firstOrNull() as? Exception)?.message ?: args.firstOrNull()?.toString()
            if (msg?.contains("UNAUTHORIZED") == true) refreshAndReconnect()
        }
        s.on("ride:updated") { args -> parse(args, Ride.serializer())?.let { _events.tryEmit(RealtimeEvent.RideUpdated(it)) } }
        s.on("driver:location") { args -> parse(args, DriverLocation.serializer())?.let { _events.tryEmit(RealtimeEvent.DriverMoved(it)) } }
        s.on("ride:offer") { args -> parse(args, Offer.serializer())?.let { _events.tryEmit(RealtimeEvent.OfferReceived(it)) } }
        s.on("ride:offer_revoked") { args ->
            parse(args, OfferRevoked.serializer())?.let { _events.tryEmit(RealtimeEvent.OfferWithdrawn(it.rideId, it.reason)) }
        }

        socket = s
        s.connect()
    }

    /** Socket.IO hands us a JSON object; its text form is all we need, whatever JSON library made it */
    private fun <T> parse(args: Array<Any?>, serializer: kotlinx.serialization.KSerializer<T>): T? {
        val text = args.firstOrNull()?.toString() ?: return null
        return runCatching { AppJson.decodeFromString(serializer, text) }
            .onFailure { System.err.println("Realtime: could not read event: ${it.message}") }
            .getOrNull()
    }

    /**
     * Driver app: sends the current position over the live connection.
     * Returns false if not connected or the server didn't confirm, so the caller can use HTTP instead.
     */
    suspend fun sendLocation(update: LocationUpdate): Boolean {
        val s = socket ?: return false
        if (!s.connected()) return false
        val payload = org.json.JSONObject(AppJson.encodeToString(LocationUpdate.serializer(), update))
        return kotlinx.coroutines.withTimeoutOrNull(5_000) {
            kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                s.emit("driver:location", arrayOf<Any>(payload)) { reply ->
                    val ok = reply.firstOrNull()?.toString()?.contains("\"ok\":true") == true
                    if (cont.isActive) cont.resumeWith(Result.success(ok))
                }
            }
        } ?: false
    }

    /** Server rejected our token (expired): get a fresh one and connect again */
    private fun refreshAndReconnect() {
        scope.launch {
            disconnect()
            if (client.refreshTokens() != null) {
                delay(300)
                connect()
            }
        }
    }

    @Synchronized
    fun disconnect() {
        socket?.off()
        socket?.disconnect()
        socket = null
        _connected.value = false
    }
}
