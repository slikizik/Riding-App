package bw.ridingapp.core

import androidx.test.core.app.ApplicationProvider
import bw.ridingapp.core.push.FirebaseConfig
import bw.ridingapp.core.push.Push
import com.google.firebase.FirebaseApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushInitTest {
    @Test fun staysOffWithoutConfigAndStartsFirebaseWithIt() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        Push.init(ctx, FirebaseConfig("", "", "", ""))
        assertFalse(Push.enabled)

        Push.init(ctx, FirebaseConfig("1:123456789012:android:aaaa1111", "AIzaFakeRiderKey000000000000000000000", "riding-demo", "123456789012"))
        assertTrue(Push.enabled)
        assertEquals("riding-demo", FirebaseApp.getInstance().options.projectId)
    }
}
