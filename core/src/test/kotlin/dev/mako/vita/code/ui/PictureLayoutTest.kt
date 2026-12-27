package dev.mako.vita.code.ui

import android.graphics.Bitmap
import android.graphics.Color as Ink
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import dev.mako.vita.code.ui.theme.Day
import dev.mako.vita.code.ui.theme.Night
import dev.mako.vita.protocol.CodeToken
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PictureLayoutTest {
    @get:Rule val folder = TemporaryFolder()
    private val phone = 1080f / 2400
    private val desk = 16f / 9

    private fun lay(vararg shapes: Float?) = pictureTiles(shapes.toList(), 345f, 6f, 440f)
    private fun whole(tile: PictureTile, shape: Float) = assertEquals(shape, tile.width / tile.height, 0.01f)

    @Test
    fun `phone screenshots stand beside each other and whole`() {
        for (count in 2..4) {
            val laid = lay(*Array(count) { phone })
            assertEquals(1, laid.tiles.map { it.top }.distinct().size)
            laid.tiles.forEach { whole(it, phone) }
            assertEquals(345f, laid.width, 0.01f)
        }
        val alone = lay(phone).tiles.single()
        whole(alone, phone)
        assertEquals(440f, alone.height, 0.01f)
    }

    @Test
    fun `other pictures fill the width, keep their shapes and never overlap`() {
        whole(lay(desk).tiles.single(), desk)
        assertEquals(2, lay(desk, desk, desk).tiles.map { it.top }.distinct().size)
        val sets = listOf(listOf(desk, phone), listOf(desk, desk, desk), listOf(1f, phone, desk, 1f), listOf(desk, phone, null, 1f, 0.7f), List(9) { phone }, List(6) { desk }, listOf(phone, null))
        for (set in sets) for (room in listOf(120f, 345f, 480f)) {
            val laid = pictureTiles(set, room, 6f, 440f)
            assertEquals(set.size, laid.tiles.size + laid.more)
            laid.tiles.forEachIndexed { at, tile ->
                set[at]?.let { whole(tile, it) }
                assertTrue("$set $room $tile", tile.left >= 0 && tile.left + tile.width <= room + 0.01f && tile.top + tile.height <= laid.height + 0.01f)
                laid.tiles.drop(at + 1).forEach { other -> assertTrue("$tile $other", tile.left + tile.width <= other.left || tile.top + tile.height <= other.top) }
            }
        }
        assertEquals(3, lay(*Array(9) { phone }).more)
    }

    @Test
    fun `extremes stay within reach of a finger and small pictures are not blown up`() {
        assertEquals(64f, pictureTiles(listOf(1f), 345f, 6f, 480f, widest = 64f).tiles.single().width, 0.01f)
        for (shape in listOf(100f, 0.001f, Float.NaN, 0f, Float.POSITIVE_INFINITY)) lay(shape).tiles.single().let { assertTrue("$shape $it", it.width >= 48f && it.height in 48f..440f) }
        assertTrue(pictureTiles(emptyList(), 345f, 6f, 440f).tiles.isEmpty())
        assertTrue(pictureTiles(listOf(1f, 1f), 0f, 6f, 440f).tiles.isEmpty())
    }

    @Test
    fun `a picture is remembered with its size and its colors`() {
        val file = File(folder.root, "pictures")
        val picture = Bitmap.createBitmap(90, 200, Bitmap.Config.ARGB_8888).apply { for (y in 0 until 200) for (x in 0 until 90) setPixel(x, y, if (y < 100) Ink.RED else Ink.BLUE) }
        val memory = PictureMemory(file, CoroutineScope(Dispatchers.Unconfined))
        assertNull(memory.look("a"))
        memory.keep("a", PictureLook.of(picture, 1080, 2400)!!)
        memory.write()
        val look = PictureMemory(file, CoroutineScope(Dispatchers.Unconfined)).look("a")
        assertNotNull(look)
        assertEquals(1080 to 2400, look!!.width to look.height)
        assertTrue(Ink.red(look.colors.first()) > 200 && Ink.blue(look.colors.last()) > 200)
        file.writeText("broken")
        assertNull(PictureMemory(file, CoroutineScope(Dispatchers.Unconfined)).look("a"))
    }

    @Test
    fun `code can be read on every line and word of a change`() {
        for (colors in listOf(Night, Day)) for (ground in listOf(colors.ground, colors.raised)) {
            val inks = CodeColors(colors, ground)
            val grounds = listOf(ground, inks.addedLine, inks.removedLine, inks.addedWord.compositeOver(inks.addedLine), inks.removedWord.compositeOver(inks.removedLine))
            for (token in CodeToken.entries) for (under in grounds) assertTrue("$token on $under is ${contrastOf(inks.of(token), under)}", contrastOf(inks.of(token), under) >= ReadableContrast)
            for (color in listOf(inks.quiet, inks.number)) for (under in grounds.take(3)) assertTrue("$color on $under", contrastOf(color, under) >= ReadableContrast)
        }
        assertEquals(Color.White, Color.White.readableOn(Color.White, listOf(Color.Black)))
    }
}
