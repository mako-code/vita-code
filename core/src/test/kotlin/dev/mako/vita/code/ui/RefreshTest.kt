package dev.mako.vita.code.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.motion.Wave
import dev.mako.vita.code.ui.motion.waveEnergy
import dev.mako.vita.code.ui.strand.PullRefresh
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.waveLook
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pulling a list down to ask again, as it is seen from frame to frame. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RefreshTest {
    private var busy by mutableStateOf(false)
    private var shown by mutableStateOf(true)
    private var asked = 0
    private var instant = false
    private var there by mutableStateOf(true)
    private var dense by mutableStateOf(1f)
    private val hero = Hero()
    private lateinit var room: Showroom
    private var down = 0L
    private var y = 0f
    private val view get() = room.root as View

    private fun start(wave: Boolean, dark: Boolean = true, still: Boolean = false) {
        if (still) android.provider.Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        room = Showroom(still) {
            VitaTheme(dark) {
                CompositionLocalProvider(LocalHero provides hero, LocalTabShown provides shown, LocalDensity provides Density(LocalDensity.current.density * dense, 1f)) {
                    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
                        if (wave && there) Wave(waveLook(RuntimeEnvironment.getApplication(), WaveChoice(), dark), waveEnergy(1), Modifier.fillMaxWidth().height(176.dp))
                        PullRefresh(busy, "Refresh", { asked++; busy = true; if (instant) busy = false }, Modifier.fillMaxSize(), top = 24.dp, wave = wave) {
                            LazyColumn(Modifier.fillMaxSize()) {
                                item { Text("Two agents working", Vita.type.headline, Modifier.padding(start = 24.dp, top = if (wave) 112.dp else 64.dp, bottom = 16.dp)) }
                                item { Rows { repeat(20) { ValueRow("Row $it", "Value") } } }
                            }
                        }
                    }
                }
            }
        }
        room.millis(300)
    }

    private fun send(action: Int, to: Float) { y = to; MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 500f, to, 0).let { view.dispatchTouchEvent(it); it.recycle() }; room.frames() }
    private fun press() { down = SystemClock.uptimeMillis(); send(MotionEvent.ACTION_DOWN, 700f) }
    private fun pull(by: Float, frames: Int, each: () -> Unit = {}) { val from = y; repeat(frames) { send(MotionEvent.ACTION_MOVE, from + by * (it + 1) / frames); each() } }
    private fun release() = send(MotionEvent.ACTION_UP, y)

    /** How much light the line has, all of it together. */
    private fun line(): Float {
        val bits = room.picture()
        val density = view.resources.displayMetrics.density
        val ground = bits.getPixel(4, (31 * density).toInt())
        var sum = 0f
        val row = (31 * density).toInt()
        for (x in 0 until bits.width step 4) { val p = bits.getPixel(x, row); sum += max(abs((p shr 16 and 255) - (ground shr 16 and 255)), max(abs((p shr 8 and 255) - (ground shr 8 and 255)), abs((p and 255) - (ground and 255)))) }
        return sum / (bits.width / 4) / 255f
    }

    private fun follow(frames: Int): List<Float> = List(frames) { room.frames(); line() }
    private fun List<Float>.leap() = zipWithNext().maxOf { (a, b) -> abs(a - b) }

    @Test
    fun `the line goes from the pull into the running light without a leap`() {
        start(wave = false)
        press(); pull(420f, 30)
        val before = line()
        assertTrue("the pull is seen: $before", before > 0.3f)
        release()
        val after = listOf(before, line()) + follow(60)
        assertEquals(1, asked)
        assertTrue("it leaps by ${after.leap()}: ${after.take(20)}", after.leap() < 0.16f)
        busy = false
        val ends = follow(240)
        assertTrue("it leaps at its end by ${ends.leap()}", ends.leap() < 0.16f)
        assertEquals("and is gone", 0f, ends.last(), 0.001f)
        room.end()
    }

    @Test
    fun `a pull that was too short takes the line back with it`() {
        start(wave = false)
        press(); pull(190f, 20)
        val before = line()
        release()
        val after = listOf(before, line()) + follow(90)
        assertEquals(0, asked)
        assertTrue("$before, then ${after.take(12)}", before > 0.08f && after.leap() < 0.1f)
        assertEquals(0f, after.last(), 0.001f)
        room.end()
    }

    @Test
    fun `an answer that is there at once is seen once`() {
        instant = true
        start(wave = false)
        press(); pull(420f, 30); release()
        room.millis(300)
        assertTrue("nothing is seen: ${line()}", line() > 0.05f)
        room.millis(2_500)
        assertEquals(0f, line(), 0.001f)
        room.end()
    }

    @Test
    fun `a wheel that goes past the top leaves the list there`() {
        start(wave = false)
        press(); pull(-120f, 12); repeat(20) { pull(0f, 1) }; release()
        room.millis(600)
        repeat(3) { room.wheel(500f, 700f, up = true); room.millis(400) }
        assertEquals("nothing is pulled", 0f, line(), 0.001f)
        assertEquals(0, asked)
        // A finger that comes after that pulls as ever.
        press(); pull(420f, 30); release()
        assertEquals(1, asked)
        room.end()
    }

    /** How bright the wave is, all of it together. */
    private fun light(): Float { val bits = room.picture(); var sum = 0f; for (x in 0 until bits.width step 6) for (y in 0 until 420 step 6) { val p = bits.getPixel(x, y); sum += (p shr 16 and 255) }; return sum }

    @Test
    fun `a wave that comes later does not show what was asked before it`() {
        instant = true
        start(wave = true)
        press(); pull(420f, 30); release(); room.millis(4_000)
        assertEquals(1, hero.pull.asked)
        there = false; room.millis(100); there = true; room.frames(2)
        // It begins its way anew, as the very first one did, so its light only changes as slowly as it swings.
        val seen = List(20) { room.millis(100); light() }
        assertTrue("a light runs that nobody asked for: $seen", seen.max() < seen.first() * 1.12f)
        room.end()
    }

    @Test
    fun `the wave follows the list also after everything has become larger`() {
        start(wave = true)
        dense = 1.25f; room.millis(100)
        press(); pull(420f, 30)
        assertTrue("${hero.pull.share()}", hero.pull.share() > 0.5f)
        release(); room.end()
    }

    /** Pictures of the upper part, one below the other, with the time beside them. */
    private fun strip(name: String, wave: Boolean, dark: Boolean = true, still: Boolean = false, act: (shot: (String) -> Unit) -> Unit) {
        val folder = File(System.getenv("VITA_PICTURES") ?: return, name).apply { deleteRecursively(); mkdirs() }
        busy = false; shown = true
        start(wave, dark, still)
        var at = 0
        act { what ->
            val all = room.picture()
            val part = Bitmap.createBitmap(all, 0, 0, all.width, (230 * view.resources.displayMetrics.density).toInt())
            File(folder, "${"%02d".format(at++)}-$what.png").outputStream().use { part.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        room.end()
    }

    @Test
    fun pictures() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        for (wave in listOf(true, false)) for (dark in listOf(true, false)) strip("slow-${if (wave) "wave" else "line"}-${if (dark) "dark" else "light"}", wave, dark) { shot ->
            shot("rest"); press()
            for (step in 1..4) { pull(105f, 8); shot("pull$step") }
            release(); shot("let-go")
            for (step in 1..12) { room.millis(if (step < 5) 66 else 150); shot("asks$step") }
            busy = false
            for (step in 1..8) { room.millis(150); shot("done$step") }
        }
        for (wave in listOf(true, false)) strip("quick-${if (wave) "wave" else "line"}", wave) { shot ->
            instant = true
            press(); pull(420f, 30); shot("pulled"); release()
            for (step in 1..14) { room.millis(116); shot("after$step") }
            instant = false
        }
        for (wave in listOf(true, false)) strip("early-${if (wave) "wave" else "line"}", wave) { shot ->
            press(); pull(210f, 20); shot("pulled"); release()
            for (step in 1..8) { room.millis(66); shot("back$step") }
            press(); pull(210f, 20); shot("again"); pull(-210f, 20); shot("pushed-back"); release(); room.millis(200); shot("rest")
        }
        for (wave in listOf(true, false)) strip("still-${if (wave) "wave" else "line"}", wave, still = true) { shot ->
            shot("rest"); press(); pull(420f, 30); shot("pulled"); release(); shot("let-go"); room.millis(300); shot("asks"); busy = false; room.millis(300); shot("done")
        }
    }
}
