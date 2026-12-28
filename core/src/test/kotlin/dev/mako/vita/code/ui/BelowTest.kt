package dev.mako.vita.code.ui

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.kit.Figures
import dev.mako.vita.code.ui.motion.Beat
import dev.mako.vita.code.ui.motion.Below
import dev.mako.vita.code.ui.motion.Beneath
import dev.mako.vita.code.ui.motion.Drifter
import dev.mako.vita.code.ui.motion.LocalBelow
import dev.mako.vita.code.ui.motion.Wave
import dev.mako.vita.code.ui.motion.WaveBody
import dev.mako.vita.code.ui.motion.drawStrips
import dev.mako.vita.code.ui.motion.lights
import dev.mako.vita.code.ui.motion.mirrorsWave
import dev.mako.vita.code.ui.motion.rememberLoop
import dev.mako.vita.code.ui.motion.separateWaves
import dev.mako.vita.code.ui.motion.waveEnergy
import dev.mako.vita.code.ui.sign.Face
import dev.mako.vita.code.ui.sign.Going
import dev.mako.vita.code.ui.sign.Sign
import dev.mako.vita.code.ui.sign.signSeed
import dev.mako.vita.code.ui.strand.WorkSign
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WithWave
import dev.mako.vita.code.ui.theme.waveLook
import java.io.File
import java.time.Duration
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock

/** The window with its holes and what is drawn under it, put together, beside a window that draws everything. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w412dp-h400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BelowTest {
    private var height = 400
    private var time = 1_000_000_000L
    private var lower by mutableIntStateOf(0)
    private var seen by mutableFloatStateOf(1f)
    private var there by mutableStateOf(true)
    private var word by mutableStateOf("Two agents work")
    private var name = ""
    private var clock by mutableStateOf("3m 10s")

    /** Keeps the picture that the display would have under the window. */
    private inner class Easel(val picture: Bitmap) : Beneath {
        override var ready = true
        var opened = 0
        var closed = 0
        var frames = 0

        /** Off where frames are only counted, and nobody looks at what lies under the window. */
        var paints = true
        private var packed: Bitmap? = null
        private fun paint(all: List<Drifter>) {
            val parts = separateWaves(all, picture.width, picture.height)
            if (height == 880) assertEquals("separate header and progress", 2, parts.size)
            var high = 0
            for (part in parts) {
                val area = part.bounds
                val crop = part.buffer
                assertEquals(area.size, crop.size)
                assertEquals("horizontal dither phase", 0, (area.left - crop.left) and 7)
                assertEquals("vertical dither phase", 0, (area.top - crop.top) and 7)
                assertTrue("the strips cannot overlap or waste the gap", crop.top - high in 0..7)
                assertTrue(crop.right <= picture.width && crop.bottom <= picture.height)
                high = crop.bottom
            }
            val width = parts.maxOf { it.buffer.right }
            val pixels = packed?.takeIf { it.width >= width && it.height >= high }
                ?: Bitmap.createBitmap(width, high, Bitmap.Config.ARGB_8888).also { packed = it }
            CanvasDrawScope().drawStrips(Canvas(pixels), parts)
            val canvas = Canvas(picture)
            for (part in parts) {
                val area = part.bounds
                val source = with(part.buffer) { android.graphics.Rect(left, top, right, bottom) }
                canvas.drawBitmap(pixels, source, android.graphics.Rect(area.left, area.top, area.right, area.bottom), null)
            }
        }
        override fun open(all: List<Drifter>): Boolean { opened++; paint(all); return true }
        override fun show(all: List<Drifter>, at: Long) { frames++; if (paints) paint(all) }
        override fun close() { closed++ }
        override fun end() = Unit
    }

    private lateinit var easel: Easel
    private lateinit var below: Below
    private lateinit var view: View

    private fun room(under: Boolean, dark: Boolean = true, set: WaveSet = WaveSet.Mako, rtl: Boolean = false, waits: Boolean = false): Showroom {
        val hero = Hero()
        val body = WaveBody()
        if (under) easel = Easel(Bitmap.createBitmap(824, height * 2, Bitmap.Config.ARGB_8888))
        return Showroom {
            Stand(dark) {
                val here = LocalView.current
                val own = androidx.compose.runtime.remember { if (!under) null else Below(here, { time }) { easel }.also { below = it; view = here; it.follow() } }
                val look = waveLook(LocalContext.current, WaveChoice(set), dark)
                CompositionLocalProvider(LocalHero provides hero, LocalBelow provides own, LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) { WithWave(look) {
                    Box(Modifier.graphicsLayer { alpha = seen }) { Wave(look, waveEnergy(2), Modifier.fillMaxWidth().height(206.dp), waits = waits, body = body, on = Vita.colors.ground, whole = { seen == 1f }) }
                    Text(word, Vita.type.headline, Modifier.padding(start = 24.dp, top = 134.dp))
                    Box(Modifier.offset(y = 190.dp + lower.dp).padding(horizontal = 12.dp).fillMaxWidth().height(168.dp).background(Vita.colors.raised, Shapes.card).mirrorsWave(Shapes.card)) {
                        FaceTile(Face.Wave(Sign(WaveSet.Aurora, signSeed("Pocket"))), 36.dp, Modifier.padding(start = 16.dp, top = 14.dp), Going.Works, "$name one", on = Vita.colors.raised)
                        if (there) FaceTile(Face.Glyph("AB"), 33.5.dp, Modifier.padding(start = 16.dp, top = 80.dp), Going.Waits, "$name two", Sign(WaveSet.Copper, 3), on = Vita.colors.raised)
                        Figures(clock, Vita.type.value, Modifier.offset(x = 300.dp, y = 14.dp), up = true, clock = true, on = Vita.colors.raised)
                        Text("Faster settings page", Vita.type.row, Modifier.padding(start = 70.dp, top = 14.dp))
                    }
                    Row(Modifier.offset(y = (height - 36).dp).padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        val loop = rememberLoop(2_200)
                        val light = listOf(Color.Transparent, Color.Cyan, Color.White, Color.Transparent)
                        Text("Running the tests of the settings", Vita.type.row, Modifier.lights(Vita.colors.ground, { loop.value.toBits() }) {
                            val middle = size.width * loop.value
                            drawRect(Brush.linearGradient(light, Offset(middle - 60f, 0f), Offset(middle + 60f, 0f)), blendMode = BlendMode.SrcAtop)
                        })
                        WorkSign(on = Vita.colors.ground)
                    }
                } }
            }
        }
    }

    private fun Showroom.on(count: Int) = repeat(count) { time += 8_333_333; frames(1) }

    private fun together(holes: Bitmap): Bitmap = easel.picture.copy(Bitmap.Config.ARGB_8888, true).also { Canvas(it).drawBitmap(holes, 0f, 0f, null) }

    private fun differ(a: Bitmap, b: Bitmap): Pair<Int, Int> {
        assertEquals(a.width, b.width)
        val x = IntArray(a.width * a.height).also { a.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
        val y = IntArray(x.size).also { b.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
        var most = 0
        var many = 0
        val channels = intArrayOf(0, 8, 16, 24)
        for (i in x.indices) if (x[i] != y[i]) {
            many++
            for (shift in channels) most = maxOf(most, abs((x[i] shr shift and 255) - (y[i] shr shift and 255)))
        }
        return most to many
    }

    @After
    fun rest() { Beat.of.moved = null }

    private fun keep(name: String, vararg pictures: Bitmap) {
        val folder = System.getenv("VITA_PICTURES")?.let(::File) ?: return
        val sheet = Bitmap.createBitmap(pictures.sumOf { it.width }, pictures[0].height, Bitmap.Config.ARGB_8888)
        var x = 0f
        for (one in pictures) { Canvas(sheet).drawBitmap(one, x, 0f, null); x += one.width }
        File(folder, "below-$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun alike(name: String, dark: Boolean = true, set: WaveSet = WaveSet.Mako, rtl: Boolean = false, waits: Boolean = false) {
        this.name = name
        // One after the other: streams of the same thread would go on together.
        val pictures = room(false, dark, set, rtl, waits).run { on(120); List(6) { if (it == 1) clock = "3m 11s"; on(7); picture() }.also { end(); clock = "3m 10s" } }
        time += 5_000_000_000L
        // The streams of a thread go on from page to page for a second.
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
        val room = room(true, dark, set, rtl, waits)
        // Keep every animation step. Rasterize the surface only near the six
        // sampled frames, just as the reference window draws only when sampled.
        easel.paints = false
        // Only what the window has drawn before can go under it.
        room.picture()
        room.on(120)
        assertTrue("$name: it lies under the window", below.shown)
        for ((index, old) in pictures.withIndex()) {
            if (index == 1) clock = "3m 11s"
            room.on(4)
            easel.paints = true
            val before = easel.frames
            room.on(3)
            assertTrue("the surface delivered a new frame", easel.frames > before)
            easel.paints = false
            val holes = room.picture()
            assertEquals("$name: a hole", 0, holes.getPixel(400, 120) ushr 24)
            val both = together(holes)
            val (most, many) = differ(old, both)
            if (most > 1) keep("$name-$index", old, both, easel.picture, holes)
            println("~~ $name, $index: at most $most of 255 on $many pixels")
            assertTrue("$name, $index: $most of 255 on $many pixels", most <= 1)
        }
        room.end()
        clock = "3m 10s"
    }

    @Test
    fun `both together are what the window alone would be`() {
        alike("dark")
        alike("light", dark = false)
    }

    @Test
    @Config(qualifiers = "w412dp-h880dp-xhdpi")
    fun `also from the right, in other colors, and while somebody waits`() {
        height = 880
        alike("right to left", rtl = true, set = WaveSet.Prism)
        alike("waits", waits = true, set = WaveSet.Ember)
    }

    /** The window draws, as it does for anything that has changed on it. */
    private fun Showroom.draws(): Bitmap { view.viewTreeObserver.dispatchOnPreDraw(); return picture() }

    private fun under(): Showroom = room(true).apply { easel.paints = false; picture(); on(120); assertTrue(below.shown); draws() }

    @Test
    fun `detaching after activity teardown never touches the released layer`() {
        val room = under()
        val before = easel.closed
        below.end()
        assertFalse(below.shown)
        room.end()
        assertEquals(before, easel.closed)
    }

    private fun open(picture: Bitmap) = picture.getPixel(400, 120) ushr 24 == 0

    @Test
    fun `whatever moves on the page brings the wave back into the window in the same frame`() {
        name = "moves"
        val room = under()
        assertTrue(open(room.draws()))
        lower = 7
        room.on(1)
        assertFalse("the card has moved", open(room.draws()))
        assertFalse(below.shown)
        assertEquals("and the surface goes with that frame", 1, easel.closed)
        room.on(120)
        assertTrue("once it stands, the wave goes under it again", below.shown)
        room.draws()
        seen = 0.5f
        room.on(1)
        assertFalse("see-through", open(room.draws()))
        room.on(240)
        assertFalse("and stays in it for as long as that lasts", below.shown)
        seen = 1f
        room.on(240)
        assertTrue(below.shown)
        room.end()
    }

    @Test
    fun `a word that changes leaves it where it is, and a hand brings it back at once`() {
        name = "words"
        val room = under()
        word = "One agent works"
        room.on(1)
        assertTrue(open(room.draws()))
        assertEquals(1, easel.opened)
        val before = easel.frames
        room.on(60)
        assertTrue("${easel.frames - before} frames", easel.frames - before in 29..61)
        below.touch()
        assertFalse(open(room.draws()))
        room.on(240)
        assertTrue(below.shown)
        room.end()
    }

    @Test
    fun `whatever goes on drawing on the page has it back in the window`() {
        name = "busy"
        val room = under()
        repeat(20) { word = "Two agents work $it"; room.on(2); room.draws() }
        assertFalse(below.shown)
        word = "Two agents work"
        room.on(120)
        assertTrue(below.shown)
        room.end()
    }

    @Test
    fun `one that goes from the page takes all of them back, and the others go on without it`() {
        name = "gone"
        val room = under()
        there = false
        room.on(1)
        assertFalse(below.shown)
        assertEquals(1, easel.closed)
        assertFalse(open(room.draws()))
        room.on(120)
        assertTrue(below.shown)
        there = true
        room.on(240)
        room.draws()
        there = false
        room.on(1)
        room.draws()
        room.end()
    }

    @Test
    @Config(sdk = [31, 33])
    fun `before Android 15 there is nothing under the window, and all of it is drawn as ever`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        assertNull(Below.of(activity))
        assertEquals("the window stays as it was", PixelFormat.OPAQUE, activity.window.attributes.format)
        assertNull(Beat.of.moved)
        name = "older"
        val room = room(false)
        room.on(60)
        val one = room.picture()
        assertEquals(255, one.getPixel(400, 120) ushr 24)
        room.on(30)
        assertTrue("the wave moves", differ(one, room.picture()).second > 1_000)
        room.end()
    }
}
