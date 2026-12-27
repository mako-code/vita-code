package dev.mako.vita.code.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import dev.mako.vita.code.ui.light.LightRing
import dev.mako.vita.code.ui.theme.Night
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LightRingTest {
    /** A card that is scrolled out of the window gets lower pixel by pixel. */
    @Test fun `it runs round whatever is left of a card, down to the last pixel`() {
        val ring = LightRing().apply { land() }
        val canvas = Canvas(Bitmap.createBitmap(200, 60, Bitmap.Config.ARGB_8888))
        for (step in 200 downTo 0) {
            val high = step / 5f
            for (corner in listOf(0f, high / 2, 26f)) {
                ring.draw(canvas, RoundRect(20f, 10f, 180f, 10f + high, CornerRadius(corner)), 1f, 2.625f, Night)
                ring.draw(canvas, RoundRect(20f, 10f, 20f + high, 50f, CornerRadius(corner)), 1f, 2.625f, Night)
            }
        }
    }
}
