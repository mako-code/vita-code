package dev.mako.vita.code.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.media.ImageReader
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.Passage
import dev.mako.vita.code.ui.motion.PlacePage
import dev.mako.vita.code.ui.motion.Stage
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.placeHeadline
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.Vita
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What travels takes nothing along that is not its own, and loses nothing. What is watched is all red. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WayTest {
    private fun Points.red(x: Int, y: Int, least: Int = 40) = this[x, y].let { (it shr 16 and 255) - (it shr 8 and 255) > least }

    @Test
    fun `nothing that stands around a headline comes into its strip on the way to another place`() {
        lateinit var passage: Passage
        var here by mutableIntStateOf(0)
        val room = Showroom {
            val scope = rememberCoroutineScope()
            passage = remember { Passage(scope) }
            Stand(dark = true) {
                for (place in 0..1) key(place) {
                    PlacePage(passage, place, "Place $place", place == here) {
                        Column(Modifier.fillMaxSize()) {
                            Spacer(Modifier.fillMaxWidth().height(120.dp).background(Color.Red))
                            Text("Headline $place", Vita.type.headline, Modifier.fillMaxWidth().height(60.dp).placeHeadline())
                            Spacer(Modifier.fillMaxSize().background(Color.Red))
                        }
                    }
                }
            }
        }
        room.frames(20)
        var moving = 0
        for (way in listOf(1, 0)) {
            here = way; passage.go(way)
            repeat(70) { frame ->
                room.frames()
                if (!passage.moving) return@repeat
                moving++
                val now = room.points(top = 242, bottom = 358)
                val strip = (242 until 358 step 2).sumOf { y -> (0 until now.width step 7).count { x -> now.red(x, y, 12) } }
                assertEquals("to $way, frame $frame", 0, strip)
            }
        }
        assertTrue("it was on its way for $moving frames", moving > 40)
        room.end()
    }

    /** A window in a tile: round, and a twelfth of the tile beyond it on every side. */
    @Composable
    private fun Thing(modifier: Modifier, tile: Int, title: String = "New start page") {
        val origin = rememberOrigin()
        Row(modifier.fillMaxWidth().menuOrigin(origin)) {
            Spacer(Modifier.menuPart(origin, OriginPart.Tile).size(tile.dp).drawBehind { drawCircle(Color.Red, size.width * (0.5f + 1 / 12f)) })
            Text(title, Vita.type.row, Modifier.padding(start = 12.dp).menuPart(origin, OriginPart.Title))
        }
    }

    /** Where what is red begins, and how long its upper edge is as a share of all its width. A circle ends in a point, and one that is cut in a line. */
    private class Tile(val top: Int, val flat: Float)

    private fun Bitmap.tile(): Tile? {
        val seen = points(right = 400)
        var top = -1
        var edge = 0
        var from = 400
        var to = -1
        for (y in 0 until height) for (x in 0 until 400) if (seen.red(x, y)) {
            if (top < 0) top = y
            // One row below the first, where the smoothed edge is over.
            if (y == top + 1) edge++
            from = minOf(from, x)
            to = maxOf(to, x)
        }
        return if (top < 0) null else Tile(top, edge.toFloat() / (to - from + 1))
    }

    /** The page as Android's own renderer draws it. Only that takes a buffer for what is seen through, and cuts it to its size. */
    private fun Showroom.rendered(): Bitmap {
        val view = root as View
        val node = RenderNode("page").apply { setPosition(0, 0, view.width, view.height) }
        view.draw(node.beginRecording())
        node.endRecording()
        return ImageReader.newInstance(view.width, view.height, PixelFormat.RGBA_8888, 1).use { reader ->
            val renderer = HardwareRenderer().apply { setSurface(reader.surface); setContentRoot(node); start() }
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            val picture = reader.acquireNextImage().use { image ->
                val plane = image.planes[0]
                Bitmap.createBitmap(plane.rowStride / plane.pixelStride, image.height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(plane.buffer) }
            }
            renderer.destroy()
            picture
        }
    }

    private fun flies(head: Boolean) {
        lateinit var stage: Stage<String>
        val room = Showroom {
            Stand(true) {
                stage = rememberStage()
                StageHost(stage, root = { Box(Modifier.fillMaxSize()) { Thing(Modifier.padding(start = 24.dp, top = 500.dp), 44) } }) {
                    Box(Modifier.fillMaxSize()) { if (head) Thing(Modifier.padding(start = 60.dp, top = 60.dp), 32) else Text("Another page", Vita.type.title, Modifier.padding(top = 300.dp)) }
                }
            }
        }
        room.millis(500)
        val rests = room.rendered().tile()!!.flat
        stage.push("page", Rect(48f, 1_000f, 822f, 1_088f), 40f)
        var seen = 0
        val tops = HashSet<Int>()
        fun watch(way: String) = repeat(60) { frame ->
            room.frames()
            val now = room.rendered().tile() ?: return@repeat
            seen++
            tops += now.top
            assertTrue("$way, frame $frame: the tile is cut, its upper edge is ${now.flat} of its width and $rests at rest", now.flat < 0.42f)
        }
        watch("opening")
        stage.pop()
        watch("closing")
        assertTrue("it was seen in $seen frames, at ${tops.size} heights", seen > 40 && tops.size > 15)
        room.end()
    }

    @Test
    fun `a window is whole while it flies into the head of a page and back`() = flies(head = true)

    @Test
    fun `a window is whole while it goes for a page without a head`() = flies(head = false)
}
