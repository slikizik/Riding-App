package bw.ridingapp.rider

import bw.ridingapp.core.data.ApiClient
import bw.ridingapp.rider.data.rider
import bw.ridingapp.testing.TestBackend
import bw.ridingapp.core.data.ApiError
import bw.ridingapp.core.data.CancelRequest
import bw.ridingapp.core.data.CreateRide
import bw.ridingapp.core.data.EstimateRequest
import bw.ridingapp.core.data.InMemorySessionStore
import bw.ridingapp.core.data.LatLngDto
import bw.ridingapp.core.data.OtpRequest
import bw.ridingapp.core.data.OtpVerify
import bw.ridingapp.core.data.PlaceDto
import bw.ridingapp.core.data.RateRequest
import bw.ridingapp.core.data.Realtime
import bw.ridingapp.core.data.RealtimeEvent
import bw.ridingapp.core.data.RideStatus
import bw.ridingapp.core.data.UpdateProfile
import bw.ridingapp.core.data.apiCall
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.random.Random

/**
 * Runs the app's real networking code (ApiClient, RiderApi, Realtime) against a running backend.
 * Skipped unless these are set (see README):
 *   RIDER_IT_BASE_URL     e.g. http://localhost:3100
 *   RIDER_IT_SMS_LOG      server log file (server must run with SMS_PROVIDER=console)
 *   RIDER_IT_ADMIN_PHONE  a phone made admin with `npm run create-admin`
 * The driver's side is played with plain HTTP calls, since it belongs to the driver app.
 */
class BackendIntegrationTest {
    private val baseUrl = TestBackend.baseUrl
    private val mainMall = PlaceDto(-24.6553, 25.9087, "Main Mall")
    private val riverwalk = PlaceDto(-24.665, 25.934, "Riverwalk Mall")

    @Before fun requireBackend() {
        assumeTrue("backend not configured", TestBackend.configured)
    }

    /** Signs in through the app's own client; returns the client and its session */
    private suspend fun riderClient(name: String): Pair<ApiClient, InMemorySessionStore> {
        val session = InMemorySessionStore(baseUrl!!)
        val client = ApiClient(session)
        val phone = TestBackend.randomPhone()
        val sent = apiCall { client.auth.requestOtp(OtpRequest(phone.removePrefix("+267"))) } // local format
        assertEquals(phone, sent.phone)
        val auth = apiCall { client.auth.verifyOtp(OtpVerify(sent.phone, TestBackend.latestCode(phone))) }
        session.accessToken = auth.accessToken
        session.refreshToken = auth.refreshToken
        apiCall { client.auth.updateProfile(UpdateProfile(name)) }
        return client to session
    }

    @Test fun fullRideWithLiveUpdates() = runBlocking {
        val (client, session) = riderClient("Neo")
        val (driverId, driverToken) = TestBackend.onlineDriver()
        val realtime = Realtime(session, client)
        realtime.connect()
        withTimeout(5_000) { realtime.connected.first { it } }

        val est = apiCall { client.rider.estimate(EstimateRequest(LatLngDto(mainMall.lat, mainMall.lng), LatLngDto(riverwalk.lat, riverwalk.lng))) }
        assertEquals("BWP", est.currency)
        assertEquals(listOf("economy", "comfort", "xl"), est.options.map { it.vehicleClass })

        val ride = apiCall { client.rider.requestRide(CreateRide(mainMall, riverwalk, "economy")) }
        assertEquals(RideStatus.SEARCHING, ride.status)
        assertEquals(est.options[0].fare, ride.fare)

        // Only one open ride: the server's error reaches the app as a readable ApiError
        try {
            apiCall { client.rider.requestRide(CreateRide(mainMall, riverwalk, "economy")) }
            fail("expected an error")
        } catch (e: ApiError) {
            assertEquals("RIDE_ALREADY_ACTIVE", e.code)
            assertEquals("You already have a ride in progress", e.message)
        }

        TestBackend.awaitOffer(driverToken, ride.id)
        val assigned = listen { realtime.events.filterIsInstance<RealtimeEvent.RideUpdated>().first { it.ride.status == RideStatus.DRIVER_ASSIGNED } }
        TestBackend.call("POST", "/v1/rides/${ride.id}/accept", driverToken)
        val a = withTimeout(5_000) { assigned.await() }.ride
        assertEquals(driverId, a.driver?.id)
        assertEquals("Kabo", a.driver?.name)
        assertNotNull(a.driver?.phone)
        assertTrue(a.driver?.vehicle?.plate?.startsWith("B ") == true)
        assertNotNull(a.driverLocation)

        val moved = listen { realtime.events.filterIsInstance<RealtimeEvent.DriverMoved>().first() }
        TestBackend.call("POST", "/v1/drivers/me/location", driverToken, """{"lat":-24.6558,"lng":25.909,"heading":45}""")
        val m = withTimeout(5_000) { moved.await() }.location
        assertEquals(ride.id, m.rideId)
        assertEquals(-24.6558, m.lat, 1e-9)

        val completed = listen { realtime.events.filterIsInstance<RealtimeEvent.RideUpdated>().first { it.ride.status == RideStatus.COMPLETED } }
        TestBackend.call("POST", "/v1/rides/${ride.id}/arrived", driverToken)
        TestBackend.call("POST", "/v1/rides/${ride.id}/start", driverToken)
        TestBackend.call("POST", "/v1/rides/${ride.id}/complete", driverToken)
        withTimeout(5_000) { completed.await() }

        apiCall { client.rider.rate(ride.id, RateRequest(5, "Great")) }
        val history = apiCall { client.rider.history() }
        assertEquals(ride.id, history.items.first().id)
        assertEquals(RideStatus.COMPLETED, history.items.first().status)
        assertEquals(null, apiCall { client.rider.activeRide() }.ride)

        TestBackend.call("POST", "/v1/drivers/me/offline", driverToken)
        realtime.disconnect()
    }

    @Test fun cancelWhileSearching() = runBlocking {
        val (client, _) = riderClient("Mpho")
        val ride = apiCall { client.rider.requestRide(CreateRide(mainMall, riverwalk, "comfort")) }
        val cancelled = apiCall { client.rider.cancel(ride.id, CancelRequest("changed plans")) }
        assertEquals(RideStatus.CANCELLED, cancelled.status)
        assertEquals("rider", cancelled.cancelledBy)
    }

    @Test fun expiredAccessTokenIsRefreshedAutomatically() = runBlocking {
        val (client, session) = riderClient("Lesego")
        val oldRefresh = session.refreshToken
        session.accessToken = "expired-or-invalid"
        val me = apiCall { client.auth.me() }
        assertEquals("Lesego", me.name)
        assertNotEquals("expired-or-invalid", session.accessToken)
        assertNotEquals(oldRefresh, session.refreshToken)
        assertTrue(!client.signedOut.value)
    }

    @Test fun liveConnectionRecoversFromExpiredToken() = runBlocking {
        val (client, session) = riderClient("Tumelo")
        session.accessToken = "expired-or-invalid"
        val realtime = Realtime(session, client)
        realtime.connect()
        withTimeout(8_000) { realtime.connected.first { it } }
        realtime.disconnect()
    }

    @Test fun revokedSessionSignsOut() = runBlocking {
        val (client, session) = riderClient("Kagiso")
        apiCall { client.auth.logout(bw.ridingapp.core.data.RefreshRequest(session.refreshToken!!)) }
        session.accessToken = "expired-or-invalid"
        try {
            apiCall { client.auth.me() }
            fail("expected 401")
        } catch (e: ApiError) {
            assertEquals("UNAUTHORIZED", e.code)
        }
        assertTrue(client.signedOut.value)
    }

    /** Starts listening right away, so an event sent before we await it isn't missed */
    private fun <T> kotlinx.coroutines.CoroutineScope.listen(block: suspend kotlinx.coroutines.CoroutineScope.() -> T) =
        async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED, block = block)
}
