package dev.mako.vita.code.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import dev.mako.vita.code.ui.kit.Segments
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h300dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KitSheetTest {
    /** How much of the picture is as white as the bar. */
    private fun white(still: Boolean): Int {
        val sheets = SheetStack()
        val room = Showroom(still) { Stand(true) { SheetHost(sheets) } }
        room.frames(4)
        sheets.show { SheetBody("Icon") { Column(Modifier) { Segments(listOf("Plain", "Emoji", "Letters"), 1) { } } } }
        room.millis(1_500)
        room.shot("kit-sheet-segments-$still")
        val picture = room.picture()
        val pixels = IntArray(picture.width * picture.height)
        picture.getPixels(pixels, 0, picture.width, 0, 0, picture.width, picture.height)
        room.end()
        return pixels.count { it == -1 }
    }

    @Test
    fun `the chosen segment is white in a sheet, with animations and without`() {
        // A third of 360 dp by 38 dp at two pixels each is about 18,000.
        val moving = white(still = false)
        assertTrue("with animations $moving", moving > 10_000)
        val still = white(still = true)
        assertTrue("without animations $still", still > 10_000)
    }
}
