package bw.ridingapp.driver

import android.Manifest
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import bw.ridingapp.core.ui.map.MapConfig
import bw.ridingapp.core.util.LatLng
import bw.ridingapp.driver.location.LocationTracker
import bw.ridingapp.driver.ui.MainActivity
import bw.ridingapp.testing.TestBackend
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import org.robolectric.annotation.GraphicsMode
import bw.ridingapp.core.ui.theme.ThemeStore
import bw.ridingapp.core.ui.theme.Themes
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import kotlin.random.Random

/** Stands in for GPS: the driver is parked at Main Mall, and the position is reported over HTTP */
private class FakeTracker(private val container: DriverContainer) : LocationTracker {
    private val _location = MutableStateFlow<LatLng?>(null)
    override val location: StateFlow<LatLng?> = _location
    var running = false

    override fun start() {
        running = true
        _location.value = LatLng(-24.6553, 25.9087)
        val token = container.session.accessToken
        Thread { TestBackend.call("POST", "/v1/drivers/me/location", token, """{"lat":-24.6553,"lng":25.9087}""") }.start()
    }

    override fun stop() { running = false }
}

/**
 * Drives the real driver screens against a running backend: sign-up, application, approval,
 * going online, a ride request, the whole trip, rating and earnings. Skipped without a backend.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DriverUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var tracker: FakeTracker

    @Before fun setUp() {
        assumeTrue("backend not configured", TestBackend.configured)
        val app = ApplicationProvider.getApplicationContext<DriverApp>()
        app.getSharedPreferences("session", Context.MODE_PRIVATE).edit().clear().putString("server", TestBackend.baseUrl).commit()
        tracker = FakeTracker(app.container)
        app.container.tracker = tracker
        MapConfig.enabled = false // the native map can't run in this test environment
        ThemeStore.select(Themes.byId(System.getenv("APP_THEME")))
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS,
        )
    }

    /** Saves a picture of the screen when SCREENSHOT_DIR is set (for design review) */
    private fun shot(name: String) {
        val dir = System.getenv("SCREENSHOT_DIR") ?: return
        compose.waitForIdle()
        // Draw the topmost screen (or dialog) into a picture
        val view = (compose.onAllNodes(isRoot()).onLast().fetchSemanticsNode().root as androidx.compose.ui.platform.ViewRootForTest).view
        var bmp: android.graphics.Bitmap? = null
        compose.runOnUiThread {
            bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888).also {
                it.eraseColor(android.graphics.Color.WHITE)
                view.draw(android.graphics.Canvas(it))
            }
        }
        java.io.File(dir).mkdirs()
        java.io.File(dir, "${System.getenv("APP_THEME") ?: "kalahari"}-$name.png").outputStream().use { bmp!!.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun waitForText(text: String, timeoutMs: Long = 10_000) {
        try {
            compose.waitUntil(timeoutMs) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            println("---- screen while waiting for '$text' ----\n" + compose.onRoot().printToString())
            throw e
        }
    }

    private fun tap(text: String, last: Boolean = false) {
        waitForText(text)
        val nodes = compose.onAllNodesWithText(text, substring = true)
        val node = if (last) nodes.onLast() else nodes.onFirst()
        runCatching { node.performScrollTo() }
        node.assertIsDisplayed().performClick()
    }

    private fun type(index: Int, text: String) {
        compose.onAllNodes(hasSetTextAction())[index].performTextInput(text)
    }

    /** Signs up through the app and gets approved; ends on the home screen, offline */
    private fun signUpAndGetApproved(): String {
        val local = "71" + Random.nextInt(100_000, 999_999)
        waitForText("Drive and earn")
        type(0, local)
        tap("Continue")
        waitForText("Enter the code")
        type(0, TestBackend.latestCode("+267$local"))
        waitForText("What's your name?")
        type(0, "Kabo")
        tap("Done")

        waitForText("Become a driver")
        shot("driver-1-apply")
        type(0, "DL${Random.nextInt(100000, 999999)}") // licence
        type(1, "Toyota")
        type(2, "Corolla")
        type(3, "White")
        type(4, "2019")
        type(5, "b ${Random.nextInt(100, 999)} drv")
        tap("Submit application")
        waitForText("Application received")

        val token = ApplicationProvider.getApplicationContext<DriverApp>().container.session.accessToken
        val me = TestBackend.call("GET", "/v1/drivers/me", token)
        TestBackend.approveDriver(me.getString("userId"))
        shot("driver-2-pending")
        tap("Check again")
        waitForText("You're offline")
        return token!!
    }

    private fun goOnlineAndGetOffer(): String {
        shot("driver-3-offline")
        tap("Go online")
        waitForText("Looking for rides near you")
        val (_, rideId) = TestBackend.riderRequestsRide("Thabo")
        waitForText("New ride request", 20_000)
        waitForText("Rider pays P35.00 cash")
        waitForText("You earn")
        waitForText("P29.75")
        waitForText("Main Mall")
        waitForText("Thabo")
        return rideId
    }

    @Test fun fullTrip() {
        ActivityScenario.launch(MainActivity::class.java).use {
            val token = signUpAndGetApproved()
            try {
                goOnlineAndGetOffer()
                assert(tracker.running)
                shot("driver-4-request")

                tap("Accept")
                waitForText("Pick up Thabo")
                waitForText("Navigate to pickup")
                shot("driver-5-pick-up")
                tap("I've arrived")
                waitForText("Waiting for Thabo")
                waitForText("Rider didn't show up (in ") // no-show only after waiting
                tap("Start trip")
                waitForText("Drop off at Riverwalk Mall")
                tap("Complete trip")
                waitForText("End the trip?")
                tap("Complete trip", last = true) // the dialog's button
                waitForText("Collect P35.00 in cash")
                shot("driver-6-collect")

                compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("5 stars").fetchSemanticsNodes().isNotEmpty() }
                compose.onAllNodesWithContentDescription("5 stars").onFirst().performClick()
                tap("Done")
                waitForText("Looking for rides near you")
                waitForText("1 trip")
                waitForText("Fares P35.00")

                compose.onAllNodesWithContentDescription("Menu").onFirst().performClick()
                tap("Earnings and trips")
                waitForText("Riverwalk Mall")
                waitForText("Commission P5.25")
                shot("driver-7-earnings")
            } finally {
                TestBackend.call("POST", "/v1/drivers/me/offline", token)
            }
        }
    }

    @Test fun riderCancelsAfterAccepting() {
        ActivityScenario.launch(MainActivity::class.java).use {
            val token = signUpAndGetApproved()
            try {
                tap("Go online")
                waitForText("Looking for rides near you")
                val (riderToken, rideId) = TestBackend.riderRequestsRide("Naledi")
                waitForText("New ride request", 20_000)
                tap("Accept")
                waitForText("Pick up Naledi")
                TestBackend.call("POST", "/v1/rides/$rideId/cancel", riderToken, """{"reason":"changed plans"}""")
                waitForText("The rider cancelled the trip")
                waitForText("Looking for rides near you")

                tap("Go offline")
                waitForText("You're offline")
                assert(!tracker.running)
            } finally {
                runCatching { TestBackend.call("POST", "/v1/drivers/me/offline", token) }
            }
        }
    }
}
