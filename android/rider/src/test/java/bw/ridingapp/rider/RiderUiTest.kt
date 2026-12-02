package bw.ridingapp.rider

import android.Manifest
import android.content.Context
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import bw.ridingapp.rider.ui.MainActivity
import bw.ridingapp.testing.TestBackend
import bw.ridingapp.core.util.Place
import bw.ridingapp.core.util.PlaceSearch
import bw.ridingapp.core.util.LatLng
import bw.ridingapp.core.ui.map.MapConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.File
import kotlin.random.Random

/** Fixed places so the test doesn't depend on the phone's geocoder */
private class FakePlaces : PlaceSearch {
    val mainMall = Place(LatLng(-24.6553, 25.9087), "Main Mall", "Gaborone")
    val riverwalk = Place(LatLng(-24.665, 25.934), "Riverwalk Mall", "Gaborone")
    override suspend fun currentLocation() = mainMall.latLng
    override suspend fun search(query: String) = listOf(riverwalk, mainMall).filter { it.name.contains(query, ignoreCase = true) }
    override suspend fun describe(point: LatLng) = "Main Mall"
}

/**
 * Drives the real app screens (no map: this build has no Maps key) through sign-up and a
 * whole ride against a running backend. Skipped unless the RIDER_IT_* variables are set.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi") // a typical phone screen
@LooperMode(LooperMode.Mode.PAUSED)
class RiderUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Before fun setUp() {
        assumeTrue("backend not configured", TestBackend.configured)
        val app = ApplicationProvider.getApplicationContext<RiderApp>()
        app.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().putString("server", TestBackend.baseUrl).commit()
        app.container.places = FakePlaces()
        MapConfig.enabled = false // the native map can't run in this test environment
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    private fun waitForText(text: String, timeoutMs: Long = 10_000) {
        try {
            compose.waitUntil(timeoutMs) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            println("---- screen while waiting for '$text' ----\n" + compose.onRoot().printToString())
            throw e
        }
    }

    private fun tap(text: String) {
        waitForText(text)
        val node = compose.onAllNodesWithText(text, substring = true).onFirst()
        runCatching { node.performScrollTo() } // only inside scrollable panels
        node.assertIsDisplayed().performClick()
    }

    @Test fun signUpAndTakeARide() {
        val (_, driverToken) = TestBackend.onlineDriver(platePrefix = "B ${Random.nextInt(100, 999)} UI")
        try { rideFlow(driverToken) } finally {
            TestBackend.call("POST", "/v1/drivers/me/offline", driverToken)
            // Don't leave a waiting ride behind for the next run's driver
            val token = ApplicationProvider.getApplicationContext<RiderApp>().container.session.accessToken
            val ride = token?.let { runCatching { TestBackend.call("GET", "/v1/rides/active", it).optJSONObject("ride") }.getOrNull() }
            if (ride != null) runCatching { TestBackend.call("POST", "/v1/rides/${ride.getString("id")}/cancel", token) }
        }
    }

    private fun rideFlow(driverToken: String) {
        ActivityScenario.launch(MainActivity::class.java).use {
            // Sign up with a local number
            val local = "71" + Random.nextInt(100_000, 999_999)
            waitForText("Get moving")
            compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput(local)
            tap("Continue")
            waitForText("Enter the code")
            waitForText("+267 ${local.substring(0, 2)} ${local.substring(2, 5)} ${local.substring(5)}")
            compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput(TestBackend.latestCode("+267$local"))
            waitForText("What's your name?")
            compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput("Naledi")
            tap("Done")

            // Pickup comes from GPS; choose a destination and see prices
            waitForText("Where to?")
            waitForText("Main Mall")
            tap("Where to?")
            compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput("River")
            tap("Riverwalk Mall")
            waitForText("Economy")
            waitForText("Comfort")
            tap("Request Economy · P")

            // Searching, then the driver accepts
            waitForText("Finding you a driver")
            // The ride the app just requested, as the server sees it
            val riderToken = ApplicationProvider.getApplicationContext<RiderApp>().container.session.accessToken
            val rideId = TestBackend.call("GET", "/v1/rides/active", riderToken).getJSONObject("ride").getString("id")
            TestBackend.awaitOffer(driverToken, rideId)
            TestBackend.call("POST", "/v1/rides/$rideId/accept", driverToken)
            waitForText("Kabo arrives in about")
            waitForText(" UI ") // number plate
            waitForText("White Toyota Corolla")

            TestBackend.call("POST", "/v1/rides/$rideId/arrived", driverToken)
            waitForText("Your driver is waiting outside")
            TestBackend.call("POST", "/v1/rides/$rideId/start", driverToken)
            waitForText("On the way to Riverwalk Mall")
            TestBackend.call("POST", "/v1/rides/$rideId/complete", driverToken)
            waitForText("You've arrived")
            waitForText("in cash to your driver")

            // Rate and return to the start
            compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("5 stars").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithContentDescription("5 stars").onFirst().performClick()
            tap("Submit")
            waitForText("Where to?")

            // Ride shows in history
            compose.onAllNodesWithContentDescription("Menu").onFirst().performClick()
            tap("Your rides")
            waitForText("From Main Mall")
        }
    }
}
