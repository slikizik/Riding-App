package bw.ridingapp.driver

import android.Manifest
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import bw.ridingapp.driver.push.DriverPushService
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushHandlingTest {
    private val app get() = ApplicationProvider.getApplicationContext<DriverApp>()
    private val shadowNm get() = shadowOf(app.getSystemService(NotificationManager::class.java))
    private val offer = mapOf(
        "type" to "ride_offer", "rideId" to "r1", "title" to "New ride request · P35.00",
        "body" to "Pickup 110 m away: Main Mall", "expiresInSeconds" to "15",
    )

    @Before fun grant() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    @Test fun alertsTheDriverToARequestWhenTheAppIsClosed() {
        DriverPushService.handle(app, offer, inForeground = false)
        val n = shadowNm.allNotifications.single()
        assertEquals("New ride request · P35.00", shadowOf(n).contentTitle)
        assertEquals("ride_requests", n.channelId)
        assertEquals(15_000L, n.timeoutAfter)
    }

    @Test fun removesTheAlertWhenTheRequestIsWithdrawn() {
        DriverPushService.handle(app, offer, inForeground = false)
        DriverPushService.handle(app, mapOf("type" to "offer_revoked", "rideId" to "r1"), inForeground = true)
        assertEquals(0, shadowNm.allNotifications.size)
    }

    @Test fun tellsTheDriverWhenTheRiderCancels() {
        DriverPushService.handle(app, mapOf("type" to "ride_update", "title" to "Trip cancelled", "body" to "The rider cancelled the trip."), inForeground = false)
        assertEquals("Trip cancelled", shadowOf(shadowNm.allNotifications.single()).contentTitle)
    }

    @Test fun leavesRequestsToTheOpenApp() {
        DriverPushService.handle(app, offer, inForeground = true)
        assertEquals(0, shadowNm.allNotifications.size)
    }
}
