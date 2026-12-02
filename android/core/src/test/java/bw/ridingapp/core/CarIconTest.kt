package bw.ridingapp.core

import android.graphics.Bitmap
import android.graphics.Color
import bw.ridingapp.core.ui.map.carBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CarIconTest {
    @Test fun drawsTheCar() {
        val bmp = carBitmap(density = 3f)
        assertEquals(66, bmp.width)
        assertEquals(132, bmp.height)
        // Body colour in the middle, windscreen near the front, clear corner
        assertEquals(Color.parseColor("#0B5FA5"), bmp.getPixel(33, 70))
        assertEquals(Color.parseColor("#BFE3FF"), bmp.getPixel(33, 40))
        assertTrue(Color.alpha(bmp.getPixel(0, 0)) < 255)
        // Saved for a visual check
        System.getenv("CAR_ICON_OUT")?.let { File(it).outputStream().use { o -> bmp.compress(Bitmap.CompressFormat.PNG, 100, o) } }
    }
}
