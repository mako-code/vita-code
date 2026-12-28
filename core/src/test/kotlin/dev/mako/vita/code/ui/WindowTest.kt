package dev.mako.vita.code.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings
import android.view.View
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.sign.AgentSign
import dev.mako.vita.code.ui.sign.Core
import dev.mako.vita.code.ui.sign.Face
import dev.mako.vita.code.ui.sign.Going
import dev.mako.vita.code.ui.sign.PictureNote
import dev.mako.vita.code.ui.sign.Sign
import dev.mako.vita.code.ui.sign.SignSets
import dev.mako.vita.code.ui.sign.Strands
import dev.mako.vita.code.ui.sign.WindowArt
import dev.mako.vita.code.ui.sign.WindowDrawing
import dev.mako.vita.code.ui.sign.WindowLook
import dev.mako.vita.code.ui.sign.WindowPose
import dev.mako.vita.code.ui.sign.WindowShader
import dev.mako.vita.code.ui.sign.signSeed
import dev.mako.vita.code.ui.theme.Day
import dev.mako.vita.code.ui.theme.Night
import dev.mako.vita.code.ui.theme.WaveSet
import java.lang.management.ManagementFactory
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The window in front of a thread as it is seen, and what it costs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w200dp-h100dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WindowTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private var going by mutableStateOf(Going.Rests)
    private var onTop by mutableStateOf(true)
    private var twin by mutableStateOf(false)
    private var full by mutableStateOf(false)
    private val asks = Color(0xFF5CC8FF)

    private fun look(set: WaveSet?, full: Boolean, dark: Boolean = true, px: Int = 110, seed: Int = signSeed("Pocket"), strands: Int = Strands) =
        WindowLook(set, seed, full, px, strands, dark, if (dark) asks else Color(0xFF1267B0), if (dark) Night.rose else Day.rose)

    /** Two tiles of 40 dp, 30 dp from the edge and 60 dp from each other. A dp is two pixels. */
    private fun room(still: Boolean = false) = Showroom(still) {
        val round = remember { "${Rooms.incrementAndGet()}" }
        CompositionLocalProvider(LocalOnTop provides onTop) {
            Stand(true) {
                val sign = Sign(WaveSet.Aurora, signSeed("Pocket"))
                val face = if (full) Face.Glyph("AB") else Face.Wave(sign)
                Row(Modifier.padding(30.dp)) {
                    FaceTile(face, 40.dp, going = going, key = "$round one", sign = sign)
                    Row(Modifier.padding(start = 60.dp)) { FaceTile(face, 40.dp, going = going, key = if (twin) "$round one" else "$round two", sign = sign) }
                }
            }
        }
    }

    private fun Bitmap.points() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
    private fun Bitmap.tile(left: Int) = Bitmap.createBitmap(this, left - 8, 52, 96, 96)

    /** How far each two points differ, in shades of 255: the most, and in the middle. */
    private fun apart(a: Bitmap, b: Bitmap): Pair<Int, Double> {
        val one = a.points()
        val two = b.points()
        assertEquals(one.size, two.size)
        var most = 0
        var sum = 0L
        for (i in one.indices) {
            val far = maxOf(abs((one[i] shr 16 and 0xff) - (two[i] shr 16 and 0xff)), abs((one[i] shr 8 and 0xff) - (two[i] shr 8 and 0xff)), abs((one[i] and 0xff) - (two[i] and 0xff)))
            most = maxOf(most, far)
            sum += far
        }
        return most to sum.toDouble() / one.size
    }

    @Test fun `the renderer draws what the phone's own processor does`() {
        val wrong = ArrayList<String>()
        for (full in listOf(false, true)) for (dark in listOf(true, false)) for ((n, now) in Going.entries.withIndex()) for (small in listOf(false, true)) {
            val look = look(listOf(WaveSet.Aurora, WaveSet.Dusk, null)[n % 3], full, dark, if (small) 60 else 110, strands = if (small) 5 else Strands)
            val pose = WindowPose().apply { stand(now); time = if (now.flows) 40_000.7 + n else 0.0 }
            fun picture(draw: (Canvas) -> Unit) = Bitmap.createBitmap(look.px, look.px, Bitmap.Config.ARGB_8888).also { bitmap ->
                bitmap.eraseColor((if (dark) Night else Day).raised.toArgb())
                // Android refuses shaders of this kind on a picture before it asks the renderer, which can draw them there.
                draw(object : Canvas(bitmap) { override fun isHardwareAccelerated() = true })
            }
            val here = picture { WindowDrawing().draw(it, context, look, pose, look.px / 2f, look.px / 2f) }
            val there = picture { assertTrue(WindowShader.draw(it, context, look, pose, look.px / 2f, look.px / 2f)) }
            // Its very rim is smoothed in two ways.
            val inside = (look.px * 0.06f).toInt().let { side -> { of: Bitmap -> of.points().filterIndexed { i, _ -> hypot(i % look.px - look.px / 2f, i / look.px - look.px / 2f) < look.px / 2f - side } } }
            val gaps = inside(here).zip(inside(there)).map { (one, other) -> listOf(16, 8, 0).maxOf { abs((one shr it and 0xff) - (other shr it and 0xff)) } }
            val (most, middle) = gaps.max() to gaps.average()
            println("~~ $now, full $full, dark $dark, small $small: %.2f shades apart, at most $most".format(middle))
            if (middle >= 4.5 || most >= 32) wrong += "$now, full $full, dark $dark, small $small: $middle, at most $most"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun `at rest nothing asks for a frame, and what moves sleeps when nobody sees it`() {
        val room = room()
        room.millis(300)
        for (still in listOf(Going.Rests, Going.Failed, Going.Shown)) { going = still; room.millis(1_500); assertFalse("$still", room.moves) }
        for (flows in listOf(Going.Works, Going.Waits)) {
            going = flows; room.millis(1_000)
            val before = room.picture()
            room.millis(500)
            assertTrue(room.moves)
            assertFalse("$flows", before.sameAs(room.picture()))
        }
        onTop = false; room.millis(100)
        assertFalse("under another page", room.moves)
        val asleep = room.picture()
        room.millis(1_000)
        assertTrue(asleep.sameAs(room.picture()))
        onTop = true; room.millis(100)
        assertTrue(room.moves)
        room.end()
    }

    @Test fun `without animations it stands at its end at once`() {
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        going = Going.Works
        val room = room(still = true)
        room.millis(100)
        val works = room.picture()
        room.millis(500)
        assertTrue(works.sameAs(room.picture()))
        assertFalse(room.moves)
        going = Going.Rests; room.frames(3)
        val rests = room.picture()
        assertFalse(works.sameAs(rests))
        room.millis(500)
        assertTrue(rests.sameAs(room.picture()))
        room.end()
    }

    @Test fun `without animations a thread that begins to ask is drawn anew, and so is one that goes on`() {
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        for (kind in listOf(false, true)) {
            full = kind; going = Going.Works
            val room = room(still = true)
            val seen = shadowOf(room.root as View)
            // Only what was drawn once can be out of date.
            fun drawn() { room.picture(); room.frames(3); seen.clearWasInvalidated() }
            room.millis(300)
            drawn(); room.millis(300)
            assertFalse("nothing changes", seen.wasInvalidated())
            for (next in listOf(Going.Waits, Going.Works)) { drawn(); going = next; room.frames(3); assertTrue("$next, with something in the middle: $kind", seen.wasInvalidated()) }
            room.end()
        }
    }

    /** The greatest step from one frame to the next, and what is seen at the end. */
    private fun way(room: Showroom, millis: Int): Pair<Double, Bitmap> {
        var before = room.picture().tile(60)
        var most = 0.0
        repeat(millis * 120 / 1000 / 2) { room.frames(2); val now = room.picture().tile(60); most = maxOf(most, apart(before, now).second); before = now }
        return most to before
    }

    @Test fun `when the work ends the stream slows down and stays where it is`() {
        for (middle in listOf(false, true)) {
            full = middle; going = Going.Works; twin = false
            val room = room()
            room.millis(3_000)
            val moving = way(room, 1_000).first
            for (next in listOf(Going.Rests, Going.Works, Going.Waits, Going.Failed, Going.Rests)) {
                going = next
                val (step, _) = way(room, 1_200)
                println("~~ middle $middle, to $next: %.2f shades a frame at most, %.2f while it works".format(step, moving))
                assertTrue("to $next it leaps by $step", step < 3.0)
            }
            room.millis(6_000)
            assertFalse("it has come to rest", room.moves)
            val end = room.picture()
            room.millis(2_000)
            assertTrue("and is not changed for another picture", end.sameAs(room.picture()))
            room.end()
        }
    }

    @Test fun `it begins from the very picture it had at rest`() {
        val room = room()
        room.millis(500)
        val rest = room.picture().tile(60)
        going = Going.Works; room.frames(3)
        assertTrue("${apart(rest, room.picture().tile(60))}", apart(rest, room.picture().tile(60)).second < 1.0)
        room.end()
    }

    @Test fun `the same thread is in step wherever it stands, and another one is not`() {
        going = Going.Works
        val room = room()
        room.millis(2_300)
        assertFalse(room.picture().tile(60).sameAs(room.picture().tile(260)))
        twin = true
        for (now in listOf(Going.Works, Going.Waits, Going.Rests)) {
            going = now
            repeat(40) { room.frames(); val picture = room.picture(); val gap = apart(picture.tile(60), picture.tile(260)); assertTrue("$now, frame $it: $gap", gap.second < 0.05) }
        }
        room.end()
    }

    @Test fun `one picture for each look, and not for each row`() {
        val look = look(WaveSet.Coral, false)
        val one = WindowArt.of(context, look, Going.Rests)
        repeat(350) { assertSame(one, WindowArt.of(context, look(WaveSet.Coral, false), Going.Rests)) }
        assertNotEquals(one, WindowArt.of(context, look, Going.Failed))
        assertNotEquals(one, WindowArt.of(context, look(WaveSet.Coral, false, dark = false), Going.Rests))
        for (wait in 0..200) if (one.picture == null) Thread.sleep(10)
        assertEquals(110, one.picture!!.width)
    }

    @Test fun `a frame makes nothing new`() {
        val canvas = Canvas(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
        val drawing = WindowDrawing()
        val pose = WindowPose().apply { stand(Going.Works) }
        for (full in listOf(false, true)) {
            val look = look(WaveSet.Aurora, full)
            fun once() { pose.time += 1 / 60.0; drawing.draw(canvas, context, look, pose, 4f, 4f) }
            repeat(1_500) { once() }
            val times = List(400) { val from = System.nanoTime(); once(); (System.nanoTime() - from) / 1e6 }.sorted()
            val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
            val self = Thread.currentThread().id
            val before = threads.getThreadAllocatedBytes(self)
            repeat(500) { once() }
            val each = (threads.getThreadAllocatedBytes(self) - before) / 500
            fun works() { pose.time += 1 / 60.0; drawing.build(context, look, pose, 4f, 4f) }
            repeat(1_500) { works() }
            val builds = List(400) { val from = System.nanoTime(); works(); (System.nanoTime() - from) / 1e6 }.sorted()
            println("~~ window, full $full: %.3f ms to work out, %.3f ms with a picture to draw into, $each bytes".format(builds[200], times[200]))
            assertTrue("$each bytes a frame", each < 64)
        }
    }

    private fun contrast(a: Float, b: Float) = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)

    /** The darkest and the lightest point of a window where something stands in its middle. */
    private fun middle(set: WaveSet?, going: Going, dark: Boolean): ClosedFloatingPointRange<Float> {
        val look = look(set, true, dark)
        val bitmap = WindowArt.bitmap(context, look, going)
        val lights = ArrayList<Float>()
        // Where the threads begin it is another matter.
        val points = bitmap.points()
        for (y in 0 until look.px step 2) for (x in 0 until look.px step 2) if (hypot(x - look.px / 2f, y - look.px / 2f) < look.px * Core * 0.45f) lights += Color(points[y * bitmap.width + x]).luminance()
        return lights.min()..lights.max()
    }

    @Test fun `what stands in the middle can be seen on every set, dark and light`() {
        val low = ArrayList<String>()
        for (dark in listOf(true, false)) {
            val grounds = (SignSets + null).flatMap { set -> Going.entries.map { Triple(set, it, middle(set, it, dark)) } }
            println("~~ dark $dark: the middle has a light of %.3f to %.3f".format(grounds.minOf { it.third.start }, grounds.maxOf { it.third.endInclusive }))
            assertTrue(grounds.all { if (dark) it.third.endInclusive <= PictureNote.Lightest.luminance() else it.third.start >= PictureNote.Darkest.luminance() })
            val inks = AgentSign.entries.associate { it.name to (it.color(dark) ?: (if (dark) Night else Day).ink).luminance() }
            for ((name, ink) in inks) {
                val worst = grounds.minBy { minOf(contrast(ink, it.third.start), contrast(ink, it.third.endInclusive)) }
                val least = minOf(contrast(ink, worst.third.start), contrast(ink, worst.third.endInclusive))
                println("~~ dark $dark, $name: at least %.1f, on ${worst.first} when it ${worst.second}".format(least))
                if (least < 3f) low += "$name, dark $dark: $least"
            }
            // Pictures of one color, all of which are seen or lie on a ground of their own.
            val plate = Color(if (dark) PictureNote.LightGround else PictureNote.DarkGround).luminance()
            for (hue in 0 until 360 step 30) for (strength in listOf(0f, 0.5f, 1f)) for (bright in listOf(0.05f, 0.25f, 0.4f, 0.5f, 0.6f, 0.75f, 0.9f, 1f)) {
                val color = Color.hsv(hue.toFloat(), strength, bright)
                val picture = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).also { Canvas(it).drawCircle(24f, 24f, 20f, android.graphics.Paint().apply { this.color = color.toArgb() }) }
                val own = color.luminance()
                val least = if (PictureNote.of("1", picture).vanishes(dark)) contrast(own, plate) else grounds.minOf { minOf(contrast(own, it.third.start), contrast(own, it.third.endInclusive)) }
                if (least < 3f) low += "hsv $hue $strength $bright, dark $dark, on a ground ${PictureNote.of("1", picture).vanishes(dark)}: %.2f".format(least)
            }
        }
        assertEquals("${low.size}: ${low.take(12)}", 0, low.size)
    }

    private companion object {
        /** Every room has threads of its own. */
        val Rooms = java.util.concurrent.atomic.AtomicInteger()
    }
}
