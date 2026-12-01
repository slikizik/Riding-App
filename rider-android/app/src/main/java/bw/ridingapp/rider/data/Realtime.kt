package bw.ridingapp.rider.data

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
