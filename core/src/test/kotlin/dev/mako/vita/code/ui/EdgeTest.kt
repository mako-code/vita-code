package dev.mako.vita.code.ui

import android.graphics.Color.red
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EdgeTest {
    @Test
    fun `opacity follows scroll in either direction and fades reveal the ground behind the list`() {
        var before by mutableFloatStateOf(0f)
        var after by mutableFloatStateOf(0f)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        val room = Showroom {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Box(Modifier.fillMaxSize().background(Color.Blue).runsOut(40.dp, { before }, { after })
                    .softEnds(Color.Blue, across = true, size = 40.dp, before = { before }, after = { after })
                    .background(Color.Red))
            }
        }
        try {
            fun check(left: Int, right: Int, top: Int, bottom: Int) {
                room.frames(2)
                val image = room.picture()
                val x = image.width / 2
                val y = image.height / 2
                fun sample(where: String, px: Int, py: Int, expected: Int) {
                    val seen = red(image.getPixel(px, py))
                    assertTrue("$where expected $expected, saw $seen", kotlin.math.abs(seen - expected) < 6)
                }
                sample("left", 0, y, left)
                sample("right", image.width - 1, y, right)
                sample("top", x, 0, top)
                sample("bottom", x, image.height - 1, bottom)
                sample("middle", x, y, 255)
                image.recycle()
            }
            check(255, 255, 255, 255)
            before = 20f
            after = 52f
            check(128, 0, 128, 0)
            direction = LayoutDirection.Rtl
            check(0, 128, 128, 0)
            before = 44f
            after = 0f
            check(255, 0, 0, 255)
            before = 0f
            check(255, 255, 255, 255)
        } finally {
            room.end()
        }
    }
}
