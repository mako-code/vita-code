package dev.mako.vita.code.ui

import android.app.Application
import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.Reflection
import dev.mako.vita.code.ui.motion.Wave
import dev.mako.vita.code.ui.motion.WaveBody
import dev.mako.vita.code.ui.motion.mirrorsWave
import dev.mako.vita.code.ui.motion.waveEnergy
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WithWave
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.code.ui.theme.waveLook
import java.io.File
import java.lang.management.ManagementFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The top of Home as the drawing has it: the stream, a headline under it and the card that mirrors it. */
abstract class StreamStand {
    internal var working by mutableIntStateOf(2)
    internal var waits by mutableStateOf(false)
    internal var dark by mutableStateOf(true)
    internal var set by mutableStateOf(WaveSet.Mako)
    internal var there by mutableStateOf(true)
    internal var lower by mutableFloatStateOf(0f)
    internal var words by mutableStateOf(true)
    internal val scrolled = mutableFloatStateOf(0f)
    internal val body = WaveBody()
    internal val hero = Hero().apply { page(null).scrolled = { scrolled.floatValue } }

    internal fun room(still: Boolean = false): Showroom {
        if (still) Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        return Showroom(still) {
            Stand(dark) {
                val look = waveLook(LocalContext.current, WaveChoice(set), dark)
                CompositionLocalProvider(LocalHero provides hero) { WithWave(look) {
                    if (there) Wave(look, waveEnergy(working), Modifier.fillMaxWidth().height(206.dp), waits = waits, body = body)
                    if (words) Text(if (waits) "New start page waits" else if (working == 0) "All quiet" else "$working agents working", Vita.type.headline, Modifier.padding(start = 24.dp, top = 134.dp))
                    Box(Modifier.offset(y = 190.dp + lower.dp).padding(horizontal = 12.dp).fillMaxWidth().height(168.dp).background(Vita.colors.raised, Shapes.card).mirrorsWave(Shapes.card)) {
                        if (words) Column(Modifier.padding(start = 70.dp, top = 14.dp), verticalArrangement = Arrangement.spacedBy(28.dp)) {
                            for ((name, does) in listOf("Faster settings page" to "Running the tests of the settings", "New start page" to if (waits) "May I replace the old picture?" else "Comparing the two pictures")) Column {
                                Text(name, Vita.type.row)
                                Text(does, Vita.type.small, color = Vita.colors.muted)
                            }
                        }
                    }
                } }
            }
        }
    }

    /** At the odd times at which the steps of agents really come, in seconds. */
    internal val odd = listOf(0.9f, 3.1f, 3.9f, 6.6f, 9.4f, 10.1f, 13.2f, 14.0f, 17.3f, 19.4f, 20.2f, 23.5f)

    /** The mean of all three colors in a part of the picture, in dp. */
    internal fun Bitmap.mean(top: Float, bottom: Float, side: Float = 0f): Float = points().mean(top, bottom, side)
    internal fun Points.mean(top: Float, bottom: Float, side: Float = 0f): Float {
        val dp = width / 412f
        var sum = 0L
        var count = 0
        for (y in (top * dp).toInt() until (bottom * dp).toInt() step 2) for (x in (side * dp).toInt() until ((412 - side) * dp).toInt() step 3) {
            val p = this[x, y]
            sum += (p shr 16 and 255) + (p shr 8 and 255) + (p and 255)
            count += 3
        }
        return sum / count.toFloat()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w412dp-h400dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StreamTest : StreamStand() {
    /** The brightest and darkest moment, and the greatest change within half a second. */
    private fun List<Float>.span() = Triple(min(), max(), windowed(11).maxOf { it.max() - it.min() })

    @Test
    fun `a step is no flash, neither on the wave nor on the card`() {
        words = false
        val room = room()
        room.millis(1_500)
        room.draw()
        // Only said to whoever looks at the pictures. The time goes by all the same, so the steps come at the same moments of the wave.
        if (System.getenv("VITA_PICTURES") != null) {
            val calm = List(480) { room.frames(6); room.points().mean(26f, 129f) }.span()
            println("~~ without any step: %.1f to %.1f, within half a second %.1f".format(calm.first, calm.second, calm.third))
        } else room.frames(480 * 6)
        val wave = ArrayList<Float>()
        val card = ArrayList<Float>()
        for (round in 0 until 2) {
            var told = 0
            // Twenty pictures a second.
            for (frame in 0 until 480) {
                if (told < odd.size && frame / 20f >= odd[told]) { body.step(1 + told % 3); told++ }
                room.frames(6)
                val now = room.points()
                wave += now.mean(26f, 129f)
                card += now.mean(194f, 354f, 22f)
            }
        }
        val (low, high, leap) = wave.span()
        val (dim, bright, change) = card.span()
        println("~~ the wave: %.1f to %.1f, within half a second %.1f. The card: %.1f to %.1f, within half a second %.1f".format(low, high, leap, dim, bright, change))
        assertTrue("the wave is from $low to $high", low >= 33f && high <= 55f)
        assertTrue("the wave changes by $leap", leap <= 4.5f)
        assertTrue("the card is from $dim to $bright", bright <= 63f && dim > 36f)
        assertTrue("the card changes by $change", change <= 3f)
        room.end()
    }

    @Test
    fun `steps are told only while somebody sees the wave, and never closer than half a second`() {
        val room = room()
        room.millis(500)
        fun going() = body.cloth.pose.surging
        assertEquals("nobody took a step", 0, going())
        repeat(5) { body.step(1) }
        room.millis(100)
        assertEquals("what comes together goes as one", 1, going())
        body.step(1); room.millis(100)
        assertEquals(1, going())
        room.millis(450)
        assertEquals(2, going())
        repeat(30) { body.step(1); room.millis(100) }
        assertTrue("${going()}", going() in 3..6)
        room.millis(7_000)
        assertEquals("they have left", 0, going())
        scrolled.floatValue = 1_000f
        room.millis(100)
        body.step(3)
        scrolled.floatValue = 0f
        room.millis(800)
        assertEquals("nobody saw it", 0, going())
        room.end()
    }

    @Test
    fun `the card follows the light, the waiting color, the distance and the list`() {
        words = false
        val room = room()
        room.millis(1_000)
        fun card() = room.picture()
        fun light() = card().mean(192f, 300f, 22f)
        fun Bitmap.column(x: Int) = (194 until 250 step 2).map { Color(getPixel(x, it)) }
        fun place(of: FloatArray) = of.indices.maxBy { of[it] } / (of.size - 1f)
        // The brighter half of the wave is over the brighter half of the card.
        var same = 0
        var apart = 0
        repeat(40) {
            room.millis(700)
            val now = room.points()
            fun half(from: Int, top: Float, bottom: Float): Float { var sum = 0f; for (y in top.toInt() until bottom.toInt() step 2) for (x in 0 until 180 step 3) sum += Color(now[from + x, y]).luminance(); return sum }
            val wave = half(22, 20f, 140f) / half(210, 20f, 140f)
            val mirror = half(22, 193f, 280f) / half(210, 193f, 280f)
            if (wave > 1.25f || wave < 0.8f) if ((wave > 1f) == (mirror > 1f)) same++ else apart++
        }
        println("~~ the mirror was bright under the bright side $same times, $apart times not")
        assertTrue("$same to $apart", same >= 6 && same > apart * 6)
        val full = room.picture().mean(192f, 238f, 22f)
        lower = 160f; room.millis(50)
        val far = room.picture().mean(352f, 398f, 22f)
        assertTrue("further away it is weaker: $far of $full", far < full)
        lower = 0f
        waits = true; room.millis(3_000)
        fun blue(x: Int) = card().column(x).map { it.blue - it.green }.average()
        assertTrue("under the one who waits it turns to that color: ${blue(280)} and ${blue(60)}", blue(280) > blue(60) + 0.01)
        scrolled.floatValue = 1_000f; room.millis(60)
        val gone = light()
        val before = card()
        room.millis(300)
        assertTrue("without the wave nothing moves", before.sameAs(card()))
        assertTrue("the wave has left and its light with it: $gone", gone < full - 4)
        room.end()
    }

    @Test
    fun `a frame of the mirror costs next to nothing and makes nothing new`() {
        val room = room()
        room.millis(500)
        val size = Size(388f * 3, 168f * 3)
        val mirror = Reflection().apply { fit(Path().apply { addOutline(Shapes.card.createOutline(size, LayoutDirection.Ltr, Density(3f))) }, size, 3f) }
        fun once() = mirror.catch(body, 1f, 36f, 570f, false)
        repeat(3_000) { once() }
        val times = List(500) { val from = System.nanoTime(); once(); (System.nanoTime() - from) / 1e6 }.sorted()
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val self = Thread.currentThread().id
        val before = threads.getThreadAllocatedBytes(self)
        repeat(500) { once() }
        val each = (threads.getThreadAllocatedBytes(self) - before) / 500
        println("~~ mirror: ${"%.3f".format(times[250])} ms a frame, ${mirror.size} vertices, $each bytes")
        assertTrue("$each bytes a frame", each < 64)
        assertTrue("${times[250]} ms", times[250] < 0.15)
        assertTrue("${mirror.size}", mirror.size < 700)
        room.end()
    }

    @Test
    fun `without a wave, and without animations, a still light lies on it`() {
        words = false; there = false
        val room = room()
        room.millis(200)
        val lone = room.picture()
        assertTrue("it is lit", lone.mean(192f, 230f, 60f) > lone.mean(330f, 350f, 60f) + 3)
        room.millis(300)
        assertTrue(lone.sameAs(room.picture()))
        room.end()
        there = true
        val quiet = room(still = true)
        val first = quiet.picture()
        assertTrue(first.mean(192f, 230f, 60f) > first.mean(330f, 350f, 60f) + 3)
        quiet.millis(500)
        assertTrue(first.sameAs(quiet.picture()))
        quiet.end()
    }

    @Test
    fun `without animations the card has the waiting color, too, and only while somebody waits`() {
        words = false
        val quiet = room(still = true)
        fun turned(): Double {
            val now = quiet.picture()
            fun blue(x: Int) = (194 until 250 step 2).map { y -> Color(now.getPixel(x, y)).let { it.blue - it.green } }.average()
            return blue(280) - blue(60)
        }
        quiet.millis(100)
        val calm = turned()
        waits = true; quiet.millis(100)
        val waiting = turned()
        assertTrue("under the one who waits it turns to that color: $waiting, and $calm before", waiting > calm + 0.01)
        waits = false; quiet.millis(100)
        assertEquals("answered", calm, turned(), 0.0001)
        quiet.end()
    }

    @Test
    fun `words on the card can be read on every wave`() {
        words = false
        var muted = Color.Unspecified
        val room = room()
        val lows = ArrayList<String>()
        for (night in listOf(true, false)) for (one in WaveSet.entries) {
            dark = night; set = one; waits = one.ordinal % 2 == 0
            muted = if (night) Color(0xFFACACAC) else vitaColors(RuntimeEnvironment.getApplication(), Tint.entries.first(), false).muted
            var worst = 21f
            repeat(4) {
                body.step(3); room.millis(450)
                val now = room.points()
                for (y in 204 until 350 step 3) for (x in 30 until 382 step 4) {
                    val (light, low) = listOf(muted.luminance(), Color(now[x, y]).luminance()).sortedDescending()
                    worst = minOf(worst, (light + 0.05f) / (low + 0.05f))
                }
            }
            if (worst < 4.5f) lows += "$one, dark $night: %.2f".format(worst)
            if (one == WaveSet.Mako || one == WaveSet.Ice || one == WaveSet.Pearl) println("~~ gray words on the card, $one, dark $night: %.2f".format(worst))
        }
        assertEquals(emptyList<String>(), lows)
        room.end()
    }
}

/** Pictures of the same, to look at when VITA_PICTURES names a folder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w412dp-h400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StreamFilm : StreamStand() {
    private val folder = System.getenv("VITA_PICTURES")?.let { File(it, "film") }

    @Test
    fun stills() {
        assumeTrue(folder != null)
        folder!!.mkdirs()
        val room = room()
        fun shot(name: String) = File(folder, "$name.png").outputStream().use { room.picture().compress(Bitmap.CompressFormat.PNG, 90, it) }
        for (night in listOf(true, false)) {
            dark = night
            val how = if (night) "dark" else "light"
            for ((name, many) in listOf("two" to 2, "six" to 6, "nobody" to 0)) { working = many; waits = false; room.millis(3_000); if (many > 0) { body.step(3); room.millis(1_300) }; shot("$how-$name") }
            working = 2; waits = true; room.millis(3_000); shot("$how-waits")
        }
        room.end()
    }

    /** Fifteen seconds with steps at odd times, sixty pictures a second. Somebody waits from the eleventh on. */
    @Test
    fun film() {
        assumeTrue(System.getenv("VITA_FILM") != null)
        val to = File(folder!!, "frames").apply { deleteRecursively(); mkdirs() }
        val room = room()
        room.millis(1_000)
        var told = 0
        var pixels = IntArray(0)
        File(to, "all.rgba").outputStream().buffered(1 shl 20).use { out ->
            for (frame in 0 until 900) {
                if (told < odd.size && frame / 60f >= odd[told]) { body.step(1 + told % 3); told++ }
                if (frame == 660) waits = true
                room.frames(2)
                val now = room.picture()
                if (pixels.isEmpty()) pixels = IntArray(now.width * now.height).also { println("~~ film ${now.width} x ${now.height}") }
                now.getPixels(pixels, 0, now.width, 0, 0, now.width, now.height)
                val bytes = ByteArray(pixels.size * 3)
                for (i in pixels.indices) { val p = pixels[i]; bytes[i * 3] = (p shr 16).toByte(); bytes[i * 3 + 1] = (p shr 8).toByte(); bytes[i * 3 + 2] = p.toByte() }
                out.write(bytes)
            }
        }
        room.end()
    }
}
