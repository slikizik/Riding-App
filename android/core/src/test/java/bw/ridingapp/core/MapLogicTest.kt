package bw.ridingapp.core

import bw.ridingapp.core.data.ApiClient
import bw.ridingapp.core.data.InMemorySessionStore
import bw.ridingapp.core.data.RouteTracker
import bw.ridingapp.core.util.Geo
import bw.ridingapp.core.util.HeadingTracker
import bw.ridingapp.core.util.LatLng
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class GeoTest {
    private val mainMall = LatLng(-24.6553, 25.9087)

    @Test fun distance() {
        val d = Geo.distanceM(mainMall, LatLng(-24.665, 25.934))
        assertTrue("was $d", d in 2700.0..2900.0)
    }

    @Test fun bearing() {
        assertEquals(0f, Geo.bearing(mainMall, LatLng(-24.6, 25.9087)), 0.5f) // north
        assertEquals(90f, Geo.bearing(mainMall, LatLng(-24.6553, 25.95)), 0.5f) // east
        assertEquals(180f, Geo.bearing(mainMall, LatLng(-24.7, 25.9087)), 0.5f) // south
        assertEquals(270f, Geo.bearing(mainMall, LatLng(-24.6553, 25.85)), 0.5f) // west
    }

    @Test fun headingFollowsMovementAndIgnoresJitter() {
        val h = HeadingTracker()
        assertNull(h.update(mainMall))
        assertNull(h.update(LatLng(-24.65531, 25.90871))) // ~1 m: GPS jitter
        assertEquals(90f, h.update(LatLng(-24.6553, 25.9097))!!, 1f) // ~100 m east
        assertEquals(45f, h.update(LatLng(-24.65, 25.92), reportedHeading = 45.0)!!, 0.01f) // phone's own heading wins
    }
}

/** RouteTracker against a tiny local server standing in for GET /v1/route */
class RouteTrackerTest {
    private val server = MockWebServer()
    private val calls = AtomicInteger()
    private var clock = 1_000_000L

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                calls.incrementAndGet()
                return MockResponse().setHeader("Content-Type", "application/json").setBody(
                    """{"distanceM":3776,"durationS":339,"provider":"osrm","coordinates":[[25.9087,-24.6553],[25.92,-24.66],[25.934,-24.665]]}""",
                )
            }
        }
        server.start()
    }

    @After fun stop() = server.shutdown()

    @Test fun fetchesOnlyWhenNeeded() = runBlocking {
        val client = ApiClient(InMemorySessionStore(server.url("/").toString()))
        val tracker = RouteTracker(client, this, now = { clock })
        val pickup = LatLng(-24.665, 25.934)

        tracker.update(LatLng(-24.6553, 25.9087), pickup)
        val line = withTimeout(5_000) { tracker.route.first { it != null } }!!
        assertEquals(3, line.size)
        assertEquals(LatLng(-24.6553, 25.9087), line.first()) // [lng, lat] turned into LatLng
        assertEquals(1, calls.get())

        // Driver creeps forward 50 m: keep the line
        clock += 20_000
        tracker.update(LatLng(-24.6557, 25.9091), pickup)
        assertEquals(1, calls.get())

        // 300 m further: redraw
        tracker.update(LatLng(-24.6580, 25.9110), pickup)
        withTimeout(5_000) { while (calls.get() < 2) kotlinx.coroutines.delay(20) }

        // New destination (trip started): redraw right away
        tracker.update(LatLng(-24.6580, 25.9110), LatLng(-24.60, 25.92))
        withTimeout(5_000) { while (calls.get() < 3) kotlinx.coroutines.delay(20) }

        tracker.clear()
        assertNull(tracker.route.value)
    }
}
