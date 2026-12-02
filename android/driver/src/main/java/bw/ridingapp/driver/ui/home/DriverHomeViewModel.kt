package bw.ridingapp.driver.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import bw.ridingapp.core.data.ApiError
import bw.ridingapp.core.data.DriverCancelRequest
import bw.ridingapp.core.data.Earnings
import bw.ridingapp.core.data.Offer
import bw.ridingapp.core.data.RateRequest
import bw.ridingapp.core.data.RealtimeEvent
import bw.ridingapp.core.data.RefreshRequest
import bw.ridingapp.core.data.Ride
import bw.ridingapp.core.data.RideStatus
import bw.ridingapp.core.data.RouteTracker
import bw.ridingapp.core.push.Push
import bw.ridingapp.core.util.HeadingTracker
import bw.ridingapp.core.data.apiCall
import bw.ridingapp.core.util.LatLng
import bw.ridingapp.driver.DriverContainer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant

enum class DriverStage { OFFLINE, WAITING, OFFER, ON_TRIP, FINISHED }

data class DriverState(
    val restoring: Boolean = true,
    val online: Boolean = false,
    val myLocation: LatLng? = null,
    /** Direction of travel, for the car icon */
    val myBearing: Float? = null,
    /** Road line: to the pickup, then to the drop-off */
    val route: List<LatLng>? = null,
    val offer: Offer? = null,
    /** Seconds left to answer the offer */
    val offerSecondsLeft: Int = 0,
    val ride: Ride? = null,
    /** Just completed: collect cash and rate the rider */
    val finished: Ride? = null,
    val today: Earnings? = null,
    /** One-off notice, e.g. "The rider cancelled" */
    val notice: String? = null,
    val loading: Boolean = false,
    val error: String? = null,
) {
    val stage: DriverStage
        get() = when {
            finished != null -> DriverStage.FINISHED
            ride != null -> DriverStage.ON_TRIP
            offer != null -> DriverStage.OFFER
            online -> DriverStage.WAITING
            else -> DriverStage.OFFLINE
        }

    /** Seconds until the driver may report a no-show (0 = now), or null if not waiting at pickup */
    fun noShowAvailableIn(nowMs: Long): Long? {
        val r = ride ?: return null
        if (r.status != RideStatus.DRIVER_ARRIVED) return null
        val arrived = r.arrivedAt?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return null
        return maxOf(0, (arrived + NO_SHOW_WAIT_MS - nowMs) / 1000)
    }

    companion object {
        const val NO_SHOW_WAIT_MS = 5 * 60_000L
    }
}

class DriverHomeViewModel(private val c: DriverContainer) : ViewModel() {
    private val _state = MutableStateFlow(DriverState())
    val state: StateFlow<DriverState> = _state

    val userName get() = c.session.userName
    val userPhone get() = c.session.userPhone

    private var countdown: Job? = null
    private val routes = RouteTracker(c.client, viewModelScope)
    private val heading = HeadingTracker()
    /** Bumped whenever the driver goes online/offline, so a slower refresh can't undo it */
    private var onlineVersion = 0

    init {
        viewModelScope.launch { Push.register(c.client, "driver") }
        c.realtime.connect()
        viewModelScope.launch { c.realtime.events.collect(::onEvent) }
        viewModelScope.launch {
            c.tracker.location.collect { loc ->
                val bearing = loc?.let { heading.update(it) }
                _state.update { it.copy(myLocation = loc, myBearing = bearing ?: it.myBearing) }
            }
        }
        viewModelScope.launch { routes.route.collect { r -> _state.update { it.copy(route = r) } } }
        viewModelScope.launch {
            _state.map(::routeEnds).distinctUntilChanged().collect { (from, to) -> routes.update(from, to) }
        }
        viewModelScope.launch {
            refresh()
            _state.update { it.copy(restoring = false) }
        }
        // If the live connection is down, check for offers and ride changes every few seconds
        viewModelScope.launch {
            while (isActive) {
                delay(5_000)
                val s = _state.value
                if ((s.online || s.ride != null) && !c.realtime.connected.value) refresh()
            }
        }
    }

    private fun onEvent(e: RealtimeEvent) {
        when (e) {
            is RealtimeEvent.Connected -> viewModelScope.launch { refresh() }
            is RealtimeEvent.OfferReceived -> showOffer(e.offer)
            is RealtimeEvent.OfferWithdrawn -> {
                if (_state.value.offer?.rideId == e.rideId) {
                    clearOffer(
                        when (e.reason) {
                            "expired" -> "You missed a ride request"
                            "cancelled" -> "The rider cancelled their request"
                            else -> null
                        },
                    )
                }
            }
            is RealtimeEvent.RideUpdated -> onRideUpdated(e.ride)
            is RealtimeEvent.DriverMoved -> Unit
        }
    }

    private fun onRideUpdated(ride: Ride) {
        val current = _state.value.ride
        if (current != null && current.id != ride.id) return
        when {
            ride.isActive && ride.status != RideStatus.SEARCHING -> _state.update { it.copy(ride = ride) }
            ride.status == RideStatus.CANCELLED && current != null ->
                endTrip(if (ride.cancelledBy == "rider") "The rider cancelled the trip" else "The trip was cancelled")
            ride.status == RideStatus.COMPLETED && current != null ->
                _state.update { it.copy(ride = null, finished = ride) }
            // Searching again means we dropped it (from another device): nothing to show here
            current != null && ride.status == RideStatus.SEARCHING -> endTrip(null)
        }
    }

    /** Reloads everything from the server: online state, current trip, pending offer, earnings */
    fun refresh() {
        viewModelScope.launch {
            val version = onlineVersion
            try {
                val me = apiCall { c.api.me() }
                val active = apiCall { c.api.activeRide() }.ride?.takeIf { it.status != RideStatus.SEARCHING }
                val offer = if (active == null && me.isOnline) apiCall { c.api.pendingOffer() }.offer else null
                val previous = _state.value.ride
                // A trip we were showing ended while we weren't listening
                val ended = if (previous != null && active == null) {
                    apiCall { c.api.history(limit = 5) }.items.firstOrNull { it.id == previous.id }
                } else null
                _state.update {
                    it.copy(
                        online = if (version == onlineVersion) me.isOnline else it.online,
                        ride = active,
                        finished = it.finished ?: ended?.takeIf { r -> r.status == RideStatus.COMPLETED },
                        notice = if (ended?.status == RideStatus.CANCELLED) "The rider cancelled the trip" else it.notice,
                    )
                }
                if ((version == onlineVersion && me.isOnline) || active != null) c.tracker.start()
                if (offer != null && _state.value.offer?.rideId != offer.rideId) showOffer(offer)
                if (offer == null && _state.value.offer != null) clearOffer(null)
                loadEarnings()
            } catch (_: ApiError) {
                // Offline: keep what we have
            }
        }
    }

    private suspend fun loadEarnings() {
        runCatching { apiCall { c.api.earnings() } }.getOrNull()?.let { e -> _state.update { it.copy(today = e) } }
    }

    fun onAppResumed() {
        c.realtime.connect()
        refresh()
    }

    /** Which two points the road line should connect right now */
    private fun routeEnds(s: DriverState): Pair<LatLng?, LatLng?> {
        val r = s.ride
        val o = s.offer
        return when {
            r != null && r.status == RideStatus.DRIVER_ARRIVED -> LatLng(r.pickup.lat, r.pickup.lng) to LatLng(r.dropoff.lat, r.dropoff.lng)
            r != null && r.status == RideStatus.IN_PROGRESS -> s.myLocation to LatLng(r.dropoff.lat, r.dropoff.lng)
            r != null -> s.myLocation to LatLng(r.pickup.lat, r.pickup.lng)
            o != null -> s.myLocation to LatLng(o.pickup.lat, o.pickup.lng)
            else -> null to null
        }
    }

    // ---- Online / offline ----
    fun goOnline() = launchWithLoading {
        onlineVersion++
        c.tracker.start()
        apiCall { c.api.goOnline() }
        _state.update { it.copy(online = true, notice = null) }
    }

    fun goOffline() = launchWithLoading {
        onlineVersion++
        apiCall { c.api.goOffline() }
        _state.update { it.copy(online = false, offer = null) }
        countdown?.cancel()
        c.clearOfferAlert()
        if (_state.value.ride == null) c.tracker.stop()
    }

    // ---- Offers ----
    private fun showOffer(offer: Offer) {
        if (_state.value.ride != null) return
        _state.update { it.copy(offer = offer, offerSecondsLeft = offer.expiresInSeconds, notice = null, error = null) }
        c.showOfferAlert(offer)
        countdown?.cancel()
        countdown = viewModelScope.launch {
            val deadline = System.currentTimeMillis() + offer.expiresInSeconds * 1000L
            while (isActive) {
                val left = ((deadline - System.currentTimeMillis()) / 1000).toInt()
                if (left <= 0) {
                    if (_state.value.offer?.rideId == offer.rideId) clearOffer("You missed a ride request")
                    break
                }
                _state.update { it.copy(offerSecondsLeft = left) }
                delay(250)
            }
        }
    }

    private fun clearOffer(notice: String?) {
        countdown?.cancel()
        c.clearOfferAlert()
        _state.update { it.copy(offer = null, notice = notice ?: it.notice) }
    }

    fun accept() {
        val offer = _state.value.offer ?: return
        launchWithLoading {
            try {
                val ride = apiCall { c.api.accept(offer.rideId) }
                countdown?.cancel()
                c.clearOfferAlert()
                _state.update { it.copy(offer = null, ride = ride) }
            } catch (e: ApiError) {
                clearOffer(if (e.code == "OFFER_UNAVAILABLE") "That ride is no longer available" else null)
                throw e
            }
        }
    }

    fun decline() {
        val offer = _state.value.offer ?: return
        clearOffer(null)
        viewModelScope.launch { runCatching { apiCall { c.api.decline(offer.rideId) } } }
    }

    // ---- Trip ----
    fun arrived() = rideAction { c.api.arrived(it) }
    fun startTrip() = rideAction { c.api.start(it) }

    fun completeTrip() {
        val ride = _state.value.ride ?: return
        launchWithLoading {
            val done = apiCall { c.api.complete(ride.id) }
            _state.update { it.copy(ride = null, finished = done) }
            loadEarnings()
        }
    }

    /** Driver can't do the trip: it goes back to other drivers */
    fun dropTrip(reason: String) {
        val ride = _state.value.ride ?: return
        launchWithLoading {
            apiCall { c.api.cancel(ride.id, DriverCancelRequest(reason = reason)) }
            endTrip("Trip cancelled. We'll find the rider another driver.")
        }
    }

    fun riderNoShow() {
        val ride = _state.value.ride ?: return
        launchWithLoading {
            apiCall { c.api.cancel(ride.id, DriverCancelRequest(riderNoShow = true)) }
            endTrip("Trip cancelled: rider didn't show up")
        }
    }

    private fun endTrip(notice: String?) {
        _state.update { it.copy(ride = null, notice = notice) }
        if (!_state.value.online) c.tracker.stop()
    }

    fun rateRider(stars: Int) {
        val ride = _state.value.finished ?: return
        launchWithLoading {
            try {
                apiCall { c.api.rate(ride.id, RateRequest(stars)) }
            } catch (e: ApiError) {
                if (e.code != "ALREADY_RATED") throw e
            }
            finishDone()
        }
    }

    fun finishDone() {
        _state.update { it.copy(finished = null) }
        if (!_state.value.online) c.tracker.stop()
    }

    fun dismissNotice() = _state.update { it.copy(notice = null, error = null) }

    private fun rideAction(call: suspend (String) -> Ride) {
        val ride = _state.value.ride ?: return
        launchWithLoading { _state.update { it.copy(ride = apiCall { call(ride.id) }) } }
    }

    fun signOut() {
        viewModelScope.launch {
            runCatching { apiCall { c.api.goOffline() } }
            c.tracker.stop()
            Push.unregister(c.client)
            c.session.refreshToken?.let { runCatching { apiCall { c.client.auth.logout(RefreshRequest(it)) } } }
            c.realtime.disconnect()
            c.session.clear()
            c.client.markSignedOut()
        }
    }

    private fun launchWithLoading(block: suspend () -> Unit) {
        if (_state.value.loading) return
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                block()
            } catch (e: ApiError) {
                _state.update { it.copy(error = e.message) }
                if (e.code == "INVALID_STATE" || e.code == "NOT_FOUND") refresh()
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }
    }
}
