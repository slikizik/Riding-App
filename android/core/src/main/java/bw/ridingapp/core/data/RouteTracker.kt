package bw.ridingapp.core.data

import bw.ridingapp.core.util.Geo
import bw.ridingapp.core.util.LatLng
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import retrofit2.http.GET
import retrofit2.http.Query

@Serializable
data class RouteResponse(
    val distanceM: Int,
    val durationS: Int,
    val provider: String = "",
    /** [lng, lat] pairs, or null when only a straight-line estimate is available */
    val coordinates: List<List<Double>>? = null,
)

interface RouteApi {
    /** Points as "lat,lng" */
    @GET("v1/route") suspend fun route(@Query("from") from: String, @Query("to") to: String): RouteResponse
}

/**
 * Keeps the road line between two moving points (e.g. driver and pickup) up to date without
 * asking the server on every location update: only when the destination changes, the start
 * has moved more than [moveThresholdM], or the line is a minute old and the car has moved.
 */
class RouteTracker(
    private val client: ApiClient,
    private val scope: CoroutineScope,
    private val moveThresholdM: Double = 150.0,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _route = MutableStateFlow<List<LatLng>?>(null)
    val route: StateFlow<List<LatLng>?> = _route

    private var lastFrom: LatLng? = null
    private var lastTo: LatLng? = null
    private var lastAt = 0L
    private var job: Job? = null

    fun update(from: LatLng?, to: LatLng?) {
        if (from == null || to == null) return clear()
        val prevFrom = lastFrom
        val prevTo = lastTo
        val newTarget = prevTo == null || Geo.distanceM(prevTo, to) > 30
        val moved = prevFrom == null || Geo.distanceM(prevFrom, from) > moveThresholdM
        val stale = prevFrom != null && now() - lastAt > 60_000 && Geo.distanceM(prevFrom, from) > 30
        if (!newTarget && !moved && !stale) return
        if (!newTarget && now() - lastAt < 15_000) return
        lastFrom = from
        lastTo = to
        lastAt = now()
        if (newTarget) _route.value = null
        job?.cancel()
        job = scope.launch {
            val r = runCatching {
                apiCall { client.service(RouteApi::class.java).route("${from.latitude},${from.longitude}", "${to.latitude},${to.longitude}") }
            }.getOrNull() ?: return@launch
            _route.value = r.coordinates?.filter { it.size >= 2 }?.map { LatLng(it[1], it[0]) }
        }
    }

    fun clear() {
        job?.cancel()
        _route.value = null
        lastFrom = null
        lastTo = null
    }
}
