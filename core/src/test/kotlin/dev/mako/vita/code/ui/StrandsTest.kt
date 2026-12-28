package dev.mako.vita.code.ui

import android.graphics.Bitmap
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.Wave
import dev.mako.vita.code.ui.motion.waveEnergy
import dev.mako.vita.code.ui.strand.Between
import dev.mako.vita.code.ui.strand.LinkForm
import dev.mako.vita.code.ui.strand.LinkMotion
import dev.mako.vita.code.ui.strand.LinkPose
import dev.mako.vita.code.ui.strand.LinkScene
import dev.mako.vita.code.ui.strand.LinkState
import dev.mako.vita.code.ui.strand.NoSpark
import dev.mako.vita.code.ui.strand.PullRefresh
import dev.mako.vita.code.ui.strand.StrandForm
import dev.mako.vita.code.ui.strand.StrandStage
import dev.mako.vita.code.ui.strand.Strands
import dev.mako.vita.code.ui.strand.crossing
import dev.mako.vita.code.ui.theme.Vita
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w392dp-h330dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StrandsTest {
    @Test
    fun `the headline on the wave is readable at every moment`() {
        var dark by mutableStateOf(true)
        var working by mutableStateOf(0)
        var waits by mutableStateOf(false)
        var ink = Color.Unspecified
        val room = Showroom {
            Stand(dark) {
                val colors = Vita.colors
                ink = colors.ink
                Wave(Vita.wave, waveEnergy(working), Modifier.fillMaxWidth().height(205.dp), waits = waits, waitsAt = 0.3f)
            }
        }
        for (night in listOf(true, false)) for ((count, asks) in listOf(0 to false, 1 to false, 2 to false, 4 to false, 0 to true, 4 to true)) {
            dark = night; working = count; waits = asks
            room.millis(2_500)
            var worst = 21f
            repeat(12) {
                room.millis(700)
                val picture = room.points(48, 274, 736, 418)
                // Two lines of a headline, 24 dp from the side and from 137 dp down, at two pixels to a dp.
                for (y in 274 until 418 step 2) for (x in 48 until 736 step 3) {
                    val (light, low) = listOf(ink.luminance(), Color(picture[x, y]).luminance()).sortedDescending()
                    worst = minOf(worst, (light + 0.05f) / (low + 0.05f))
                }
            }
            println("~~ dark $night, $count at work, asks $asks: ${"%.1f".format(worst)}")
            assertTrue("dark $night, $count at work, asks $asks: ${"%.1f".format(worst)}", worst >= 4.5f)
        }
        room.end()
    }

    @Test
    fun `the wave always moves while it is seen, and strands rest when nothing happens`() {
        var working by mutableStateOf(2)
        val scrolled = mutableFloatStateOf(0f)
        val hero = Hero().apply { page(null).scrolled = { scrolled.floatValue } }
        val room = Showroom {
            CompositionLocalProvider(LocalHero provides hero) {
                Stand(true) { Wave(Vita.wave, waveEnergy(working), Modifier.fillMaxWidth().height(205.dp)) }
            }
        }
        fun moves(): Boolean { val before = room.picture(); room.millis(200); return !before.sameAs(room.picture()) }
        room.millis(1_000)
        assertTrue("it runs with the agents", moves())
        scrolled.floatValue = 1_000f
        room.millis(50)
        assertFalse("the headline is gone", moves())
        scrolled.floatValue = 0f
        assertTrue("and back again", moves())
        working = 0
        room.millis(4_000)
        assertTrue("nobody works, and it still moves", List(4) { moves() }.all { it })
        room.end()

        var state by mutableStateOf(LinkState.Live)
        val link = Showroom { Stand(true) { LinkScene(state, delay = 4) } }
        fun runs(): Boolean { val before = link.picture(); link.millis(200); return !before.sameAs(link.picture()) }
        link.millis(600)
        assertTrue("a live line lives", runs())
        state = LinkState.Broken
        link.millis(4_000)
        assertFalse("a fallen line lies still", runs())
        state = LinkState.OnItsWay
        assertTrue(runs())
        link.end()
    }

    @Test
    fun `a spark crosses the live line in the time that its delay says, again and again`() {
        for (delay in listOf(4, 180)) {
            val motion = LinkMotion().apply { aim(LinkState.Live, delay, computer = true, still = false) }
            val seen = List(120 * 8) { motion.go(1 / 120f); motion.pose.spark }
            val steps = seen.zipWithNext().filter { (before, now) -> before != NoSpark && now != NoSpark }
            assertTrue("it only goes on, and never jumps", steps.all { (before, now) -> now > before && now - before < 0.03f })
            val ways = seen.count { it != NoSpark } / 120f
            val set = seen.zipWithNext().count { (before, now) -> before == NoSpark && now != NoSpark } + if (seen.first() != NoSpark) 1 else 0
            assertTrue("$delay ms: it sets out before the phone, $set times", set >= 3 && seen.filter { it != NoSpark }.min() < 0f)
            assertTrue("and arrives", seen.max() > 1f)
            assertEquals("$delay ms", crossing(delay), ways / set, crossing(delay) * 0.35f)
        }
    }

    @Test
    fun `without animations everything stands at its end at once`() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        var working by mutableStateOf(0)
        val room = Showroom(still = true) { Stand(true) { Wave(Vita.wave, waveEnergy(working), Modifier.fillMaxWidth().height(205.dp)) } }
        val flat = room.picture()
        working = 3
        room.frames(2)
        val high = room.picture()
        assertFalse(flat.sameAs(high))
        room.millis(500)
        assertTrue(high.sameAs(room.picture()))
        room.end()
    }

    @Test
    fun `a pull asks once, when it is let go, and a small one asks nothing`() {
        var busy by mutableStateOf(false)
        var asked = 0
        val room = Showroom {
            Stand(true) { PullRefresh(busy, "Refresh", { asked++; busy = true }, Modifier.fillMaxSize()) { LazyColumn(Modifier.fillMaxSize()) { items(40) { Box(Modifier.fillMaxWidth().height(48.dp)) { Text("Row $it", Vita.type.row) } } } } }
        }
        val view = room.root as View
        fun drag(by: Float) {
            val down = SystemClock.uptimeMillis()
            fun send(action: Int, y: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 300f, y, 0).let { view.dispatchTouchEvent(it); it.recycle(); room.frames() }
            send(MotionEvent.ACTION_DOWN, 60f)
            repeat(30) { send(MotionEvent.ACTION_MOVE, 60f + by * (it + 1) / 30) }
            repeat(4) { send(MotionEvent.ACTION_MOVE, 60f + by) }
            send(MotionEvent.ACTION_UP, 60f + by)
            room.millis(600)
        }
        drag(110f)
        assertEquals("too short", 0, asked)
        drag(540f)
        assertEquals(1, asked)
        drag(540f)
        assertEquals("the answer is on its way", 1, asked)
        busy = false
        room.millis(1_500)
        drag(540f)
        assertEquals(2, asked)
        room.end()
    }

    private val stage = StrandStage().apply { width = 1_080f; height = 700f; dp = 2.6f; time = 3f }
    private fun places(form: StrandForm): FloatArray = Strands().let { it.build(form, stage); it.places.copyOf(it.size * 2) }

    @Test
    fun `a form that turns into another begins and ends as itself`() {
        fun link(reach: Float, fall: Float) = LinkForm(LinkPose().apply { this.reach = reach; this.fall = fall; live = 0.7f; from = 200f; to = 800f; level = 300f; floor = 420f })
        val up = link(1f, 0f)
        val down = link(1f, 1f)
        val between = Between(Strands.Points).apply { from = up; to = down }
        assertTrue(places(between.apply { share = 0f }).contentEquals(places(up)))
        assertTrue(places(between.apply { share = 1f }).contentEquals(places(down)))
        between.share = 0.5f
        val half = places(between)
        assertFalse(half.contentEquals(places(up)) || half.contentEquals(places(down)))
    }

    @Test
    fun `a longer delay is a slower spark`() {
        val times = listOf(1, 4, 18, 80, 400, 2_000).map(::crossing)
        assertTrue("$times", times.zipWithNext().all { (near, far) -> far > near } && times.first() > 0.4f && times.last() < 4f)
    }

    @Test
    fun `a spark leaves the phone, reaches the computer and rests before the next one`() {
        for (delay in listOf(1, 4, 80, 2_000)) for (rate in listOf(24, 60, 120)) {
            val motion = LinkMotion().apply { aim(LinkState.Live, delay, computer = true, still = false) }
            val way = List(rate * 20) { motion.go(1f / rate); motion.pose.spark }
            val seen = way.filter { it in 0f..1f }
            assertTrue("$delay ms at $rate: ${way.max()}", seen.isNotEmpty() && seen.min() < 0.1f && seen.max() > 0.9f)
            val sparks = way.zipWithNext().count { (before, now) -> before <= -1f && now > -1f }
            assertTrue("$delay ms at $rate: $sparks", sparks >= 2 && way.count { it <= -1f } > rate / 2)
        }
    }

    @Test
    fun `every form is quick`() {
        val forms = mapOf(
            "link" to LinkForm(LinkPose().apply { reach = 1f; live = 1f; to = 800f; level = 300f; floor = 400f; spark = 0.4f }),
        )
        for ((name, form) in forms) {
            val mesh = Strands()
            fun once(at: Int): Double { stage.time = at / 120f; val start = System.nanoTime(); mesh.build(form, stage); return (System.nanoTime() - start) / 1e6 }
            repeat(1_500) { once(it) }
            val times = List(400) { once(it) }.sorted()
            println("~~ $name: ${"%.3f".format(times[200])} ms a frame, slowest of 20 ${"%.3f".format(times[380])} ms, ${mesh.size} vertices")
            assertTrue("$name takes ${times[200]} ms", times[200] < 1.0)
        }
    }
}
