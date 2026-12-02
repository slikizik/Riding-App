package bw.ridingapp.rider.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import bw.ridingapp.rider.AppContainer
import bw.ridingapp.core.data.ApiError
import bw.ridingapp.core.data.CancelRequest
import bw.ridingapp.core.data.CreateRide
import bw.ridingapp.core.data.Estimate
import bw.ridingapp.core.data.EstimateRequest
import bw.ridingapp.core.data.LatLngDto
import bw.ridingapp.core.data.PlaceDto
import bw.ridingapp.core.data.RateRequest
import bw.ridingapp.core.data.RealtimeEvent
import bw.ridingapp.core.data.Ride
import bw.ridingapp.core.data.RideStatus
import bw.ridingapp.core.data.RouteTracker
import bw.ridingapp.core.push.Push
import bw.ridingapp.core.util.HeadingTracker
import bw.ridingapp.core.data.apiCall
import bw.ridingapp.core.util.LatLng
import bw.ridingapp.core.util.Place
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Which end of the trip the search screen is choosing */
enum class SearchTarget { PICKUP, DROPOFF }

/** Which panel the home screen shows */
enum class Stage { PLAN, CHOOSE, ON_RIDE, FINISHED }

data class HomeState(
    val restoring: Boolean = true,
    val myLocation: LatLng? = null,
    val pickup: Place? = null,
    val pickupResolving: Boolean = false,
    val dropoff: Place? = null,
    val searchOpen: Boolean = false,
    val searchTarget: SearchTarget = SearchTarget.DROPOFF,
    /** Set when the map should jump somewhere (e.g. a searched pickup); the screen clears it */
    val moveCameraTo: LatLng? = null,
    val query: String = "",
    val results: List<Place> = emptyList(),
    val searchLoading: Boolean = false,
    val estimate: Estimate? = null,
    val selectedClass: String? = null,
    val ride: Ride? = null,
    val driverLocation: LatLng? = null,
    /** Direction the driver's car is facing, for the car icon */
    val driverBearing: Float? = null,
    /** Road line to show: the trip while choosing, then the driver's way to you, then to the destination */
    val route: List<LatLng>? = null,
    val loading: Boolean = false,
    val error: String? = null,
) {
    val stage: Stage
        get() = when {
            ride != null && ride.isActive -> Stage.ON_RIDE
            ride != null -> Stage.FINISHED
            dropoff != null -> Stage.CHOOSE
            else -> Stage.PLAN
        }

    /** Rough minutes until the driver reaches the pickup (straight line at city speed) */
    val driverEtaMinutes: Int?
        get() {
            val d = driverLocation ?: return null
            val p = ride?.pickup ?: return null
            val meters = haversine(d, LatLng(p.lat, p.lng)) * 1.35
            return maxOf(1, (meters / (25_000.0 / 60)).roundToInt())
        }
}

class HomeViewModel(private val c: AppContainer, private val mapsEnabled: Boolean = true) : ViewModel() {
    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state

    val userName get() = c.session.userName
    val userPhone get() = c.session.userPhone

    private var searchJob: Job? = null
    private var describeJob: Job? = null
    private val routes = RouteTracker(c.client, viewModelScope)
    private val heading = HeadingTracker()

    init {
        viewModelScope.launch { Push.register(c.client, "rider") }
        viewModelScope.launch { routes.route.collect { r -> _state.update { it.copy(route = r) } } }
        viewModelScope.launch {
            _state.map(::routeEnds).distinctUntilChanged().collect { (from, to) -> routes.update(from, to) }
        }
        c.realtime.connect()
        viewModelScope.launch { c.realtime.events.collect(::onEvent) }
        viewModelScope.launch { refreshActive(); _state.update { it.copy(restoring = false) } }
        // Fallback when the live connection is down: poll the ride every few seconds
        viewModelScope.launch {
            while (isActive) {
                delay(5_000)
                if (_state.value.ride?.isActive == true && !c.realtime.connected.value) refreshActive()
            }
        }
    }

    private fun onEvent(e: RealtimeEvent) {
        when (e) {
            is RealtimeEvent.Connected -> viewModelScope.launch { refreshActive() }
            is RealtimeEvent.RideUpdated -> {
                val current = _state.value.ride
                if (current == null || current.id == e.ride.id) applyRide(e.ride)
            }
            is RealtimeEvent.DriverMoved -> {
                if (_state.value.ride?.id == e.location.rideId) {
                    val pos = LatLng(e.location.lat, e.location.lng)
                    val bearing = heading.update(pos, e.location.heading)
                    _state.update { it.copy(driverLocation = pos, driverBearing = bearing) }
                }
            }
            // Driver-app events; never sent to riders
            is RealtimeEvent.OfferReceived, is RealtimeEvent.OfferWithdrawn -> Unit
        }
    }

    private fun applyRide(ride: Ride) {
        if (_state.value.ride?.id != ride.id) heading.reset()
        val fresh = ride.driverLocation?.let { l -> LatLng(l.lat, l.lng) }
        val bearing = fresh?.let { heading.update(it, ride.driverLocation?.heading) }
        _state.update {
            it.copy(
                ride = ride,
                driverLocation = fresh ?: it.driverLocation.takeIf { _ -> ride.status in RideStatus.ACTIVE && ride.driver != null },
                driverBearing = bearing ?: it.driverBearing,
            )
        }
    }

    /** Which two points the road line should connect right now */
    private fun routeEnds(s: HomeState): Pair<LatLng?, LatLng?> {
        val r = s.ride
        val pickup = r?.pickup?.let { LatLng(it.lat, it.lng) } ?: s.pickup?.latLng
        val dropoff = r?.dropoff?.let { LatLng(it.lat, it.lng) } ?: s.dropoff?.latLng
        return when {
            s.stage == Stage.CHOOSE -> pickup to dropoff
            s.stage != Stage.ON_RIDE || r == null -> null to null
            r.status == RideStatus.DRIVER_ASSIGNED -> s.driverLocation to pickup
            r.status == RideStatus.IN_PROGRESS -> (s.driverLocation ?: pickup) to dropoff
            else -> pickup to dropoff // searching, or driver waiting at pickup
        }
    }

    /** Called on start, on reconnect and when the app comes back to the foreground */
    fun refreshActive() {
        viewModelScope.launch {
            try {
                val active = apiCall { c.api.activeRide() }.ride
                val current = _state.value.ride
                when {
                    active != null -> applyRide(active)
                    // Ride ended while we weren't listening: load its final state (e.g. completed)
                    current != null && current.isActive -> applyRide(apiCall { c.api.ride(current.id) })
                }
            } catch (_: ApiError) {
                // Offline: keep showing what we have
            }
        }
    }

    fun onAppResumed() {
        c.realtime.connect()
        refreshActive()
    }

    // ---- Planning ----
    fun onMyLocation(latLng: LatLng) {
        _state.update { it.copy(myLocation = latLng) }
        // Without a map there is no pin to drag: start from where the rider is
        if (!mapsEnabled && _state.value.pickup == null) onMapCenter(latLng)
    }

    /** The map stopped moving: the pin in the middle is the pickup point */
    fun onMapCenter(latLng: LatLng) {
        val s = _state.value
        if (s.stage != Stage.PLAN) return
        // Map settled on a pickup the rider searched for: keep its name
        if (s.pickup != null && haversine(s.pickup.latLng, latLng) < 5) return
        _state.update { it.copy(pickup = Place(latLng, "Pickup point"), pickupResolving = true) }
        describeJob?.cancel()
        describeJob = viewModelScope.launch {
            delay(300)
            val name = c.places.describe(latLng)
            _state.update { s ->
                if (s.pickup?.latLng != latLng) s
                else s.copy(pickup = Place(latLng, name ?: "Pickup point"), pickupResolving = false)
            }
        }
    }

    fun openSearch(target: SearchTarget = SearchTarget.DROPOFF) =
        _state.update { it.copy(searchOpen = true, searchTarget = target, query = "", results = emptyList()) }

    fun moveCamera(to: LatLng) = _state.update { it.copy(moveCameraTo = to) }
    fun cameraMoved() = _state.update { it.copy(moveCameraTo = null) }
    fun closeSearch() = _state.update { it.copy(searchOpen = false) }

    fun onQuery(q: String) {
        _state.update { it.copy(query = q) }
        searchJob?.cancel()
        if (q.trim().length < 3) {
            _state.update { it.copy(results = emptyList(), searchLoading = false) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(400)
            _state.update { it.copy(searchLoading = true) }
            val results = c.places.search(q.trim())
            _state.update { it.copy(results = results, searchLoading = false) }
        }
    }

    fun chooseResult(place: Place) {
        if (_state.value.searchTarget == SearchTarget.PICKUP) {
            describeJob?.cancel()
            _state.update {
                it.copy(pickup = place, pickupResolving = false, searchOpen = false, moveCameraTo = place.latLng, error = null)
            }
            if (_state.value.dropoff != null) loadEstimate()
        } else {
            _state.update { it.copy(dropoff = place, searchOpen = false, estimate = null, error = null) }
            loadEstimate()
        }
    }

    fun loadEstimate() {
        val s = _state.value
        val pickup = s.pickup ?: return
        val dropoff = s.dropoff ?: return
        launchWithLoading {
            val est = apiCall {
                c.api.estimate(EstimateRequest(pickup.latLng.toDto(), dropoff.latLng.toDto()))
            }
            _state.update { st ->
                st.copy(
                    estimate = est,
                    selectedClass = st.selectedClass?.takeIf { cls -> est.options.any { it.vehicleClass == cls } }
                        ?: est.options.firstOrNull()?.vehicleClass,
                )
            }
        }
    }

    fun clearDropoff() = _state.update { it.copy(dropoff = null, estimate = null, error = null) }
    fun selectClass(cls: String) = _state.update { it.copy(selectedClass = cls) }

    // ---- Ride ----
    fun requestRide() {
        val s = _state.value
        val pickup = s.pickup ?: return
        val dropoff = s.dropoff ?: return
        val cls = s.selectedClass ?: return
        launchWithLoading {
            val ride = apiCall {
                c.api.requestRide(
                    CreateRide(
                        pickup = PlaceDto(pickup.latLng.latitude, pickup.latLng.longitude, pickup.name),
                        dropoff = PlaceDto(dropoff.latLng.latitude, dropoff.latLng.longitude, dropoff.name),
                        vehicleClass = cls,
                    ),
                )
            }
            _state.update { it.copy(ride = ride, driverLocation = null) }
        }
    }

    fun cancelRide() {
        val ride = _state.value.ride ?: return
        launchWithLoading { applyRide(apiCall { c.api.cancel(ride.id, CancelRequest("rider_cancelled")) }) }
    }

    fun rate(stars: Int, comment: String?) {
        val ride = _state.value.ride ?: return
        launchWithLoading {
            try {
                apiCall { c.api.rate(ride.id, RateRequest(stars, comment?.trim()?.ifBlank { null })) }
            } catch (e: ApiError) {
                if (e.code != "ALREADY_RATED") throw e
            }
            finishRide()
        }
    }

    /** Back to the start, keeping the pickup so the rider can book again quickly */
    fun finishRide() = _state.update {
        it.copy(ride = null, dropoff = null, estimate = null, driverLocation = null, error = null)
    }

    /** "No drivers": ask again with the same trip */
    fun tryAgain() {
        _state.update { it.copy(ride = null) }
        requestRide()
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    fun signOut() {
        viewModelScope.launch {
            Push.unregister(c.client)
            c.session.refreshToken?.let { runCatching { apiCall { c.client.auth.logout(bw.ridingapp.core.data.RefreshRequest(it)) } } }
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
                // Our view of the ride may be stale (e.g. it was cancelled meanwhile)
                if (e.code == "INVALID_STATE" || e.code == "RIDE_ALREADY_ACTIVE") refreshActive()
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }
    }
}

private fun LatLng.toDto() = LatLngDto(latitude, longitude)

fun haversine(a: LatLng, b: LatLng): Double {
    val r = 6_371_000.0
    val dLat = Math.toRadians(b.latitude - a.latitude)
    val dLng = Math.toRadians(b.longitude - a.longitude)
    val h = sin(dLat / 2).let { it * it } +
        cos(Math.toRadians(a.latitude)) * cos(Math.toRadians(b.latitude)) * sin(dLng / 2).let { it * it }
    return 2 * r * asin(sqrt(h))
}
