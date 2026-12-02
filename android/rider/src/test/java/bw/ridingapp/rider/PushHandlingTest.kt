package bw.ridingapp.rider

import android.Manifest
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import bw.ridingapp.rider.push.RiderPushService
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
    private val app get() = ApplicationProvider.getApplicationContext<RiderApp>()
    private val shadowNm get() = shadowOf(app.getSystemService(NotificationManager::class.java))
    private val update = mapOf(
        "type" to "ride_update", "rideId" to "r1", "status" to "driver_arrived",
        "title" to "Your driver is outside", "body" to "Look for the White Toyota Corolla · B 123 ABC",
    )

    @Before fun grant() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    @Test fun showsTripUpdatesWhenTheAppIsClosed() {
        RiderPushService.handle(app, update, inForeground = false)
        val n = shadowNm.allNotifications.single()
        assertEquals("Your driver is outside", shadowOf(n).contentTitle)
        assertEquals("Look for the White Toyota Corolla · B 123 ABC", shadowOf(n).contentText)
        assertEquals("trip_updates", n.channelId)
    }

    @Test fun staysQuietWhileTheAppIsOpen() {
        RiderPushService.handle(app, update, inForeground = true)
        assertEquals(0, shadowNm.allNotifications.size)
    }

    @Test fun ignoresUnknownMessages() {
        RiderPushService.handle(app, mapOf("type" to "something_else", "title" to "x"), inForeground = false)
        assertEquals(0, shadowNm.allNotifications.size)
    }
}
