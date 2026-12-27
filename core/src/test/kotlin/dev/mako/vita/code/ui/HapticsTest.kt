package dev.mako.vita.code.ui

import android.os.Looper
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect.Composition
import android.os.Vibrator
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.effort.EffortLevel
import dev.mako.vita.code.ui.effort.EffortPanel
import dev.mako.vita.code.ui.effort.rememberEffortState
import dev.mako.vita.code.ui.kit.Mark
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.Ruler
import dev.mako.vita.code.ui.kit.Scale
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the hand feels for what it does. A stand-in for the motor writes it down. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HapticsTest {
    private class Felt(val feel: Feel, val beats: List<Knock>, val at: Long) {
        val firm = beats.sumOf { (it.strength * it.grain.weight).toDouble() }
    }

    private val felt = mutableListOf<Felt>()
    private fun feels() = felt.map { it.feel }.also { felt.clear() }

    @Before
    fun listen() {
        Haptics.listener = { feel, beats -> felt += Felt(feel, beats, SystemClock.uptimeMillis()) }
    }

    @After
    fun leave() {
        Haptics.listener = null
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun Showroom.finger(vararg way: Pair<Float, Float>, steps: Int = 24) {
        val view = root as View
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, y: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).let { view.dispatchTouchEvent(it); it.recycle(); frames() }
        send(MotionEvent.ACTION_DOWN, way[0].first, way[0].second)
        for ((from, to) in way.toList().zipWithNext()) repeat(steps) {
            val share = (it + 1f) / steps
            send(MotionEvent.ACTION_MOVE, from.first + (to.first - from.first) * share, from.second + (to.second - from.second) * share)
        }
        send(MotionEvent.ACTION_UP, way.last().first, way.last().second)
        millis(900)
    }

    @Test
    fun `one moment is answered once, by the firmest`() {
        val view = View(RuntimeEnvironment.getApplication())
        Haptics.press(view); Haptics.commit(view); Haptics.tick(view)
        pass(400)
        assertEquals(listOf(Feel.Commit), feels())
        // The button sends, and a moment later the page says that it is sent.
        Haptics.commit(view); pass(40); Haptics.commit(view); pass(400)
        assertEquals(listOf(Feel.Commit), feels())
        // A word waits until the hand is left alone, and never keeps anything else away.
        Haptics.tick(view); pass(100); Haptics.word(view, 1f); pass(300)
        assertEquals(listOf(Feel.Tick), feels())
        Haptics.word(view, 1f); pass(5); Haptics.press(view); pass(400)
        assertEquals(listOf(Feel.Word, Feel.Press), feels())
        view.isHapticFeedbackEnabled = false
        Haptics.commit(view); pass(50)
        assertEquals(emptyList<Feel>(), feels())
    }

    @Test
    fun `a press that fills up rises, and one that is given up is silent`() {
        val view = View(RuntimeEnvironment.getApplication())
        for (frame in 0..54) { Haptics.charge(view, frame / 54f); pass(8) }
        Haptics.release(view); pass(100)
        val beats = felt.filter { it.feel == Feel.Charge }
        assertEquals(8, beats.size)
        assertTrue("it rises", beats.map { it.firm }.zipWithNext().all { (a, b) -> b > a })
        assertEquals(Feel.Release, felt.last().feel)
        felt.clear()
        Haptics.charge(view, 0.3f); pass(60); felt.clear()
        Haptics.charge(view, 0f); pass(60)
        assertEquals(emptyList<Feel>(), feels())
        Haptics.charge(view, 0.3f); pass(60)
        assertEquals("it starts anew", listOf(Feel.Charge), feels())
        Haptics.charge(view, 0f)
    }

    @Test
    fun `effort grows with the level, falls again on the way back, and ends at a wall`() {
        val levels = listOf("Low", "Medium", "High", "Extra high", "Max").map { EffortLevel(it, it) }
        var chosen by mutableStateOf("Low")
        var bottom = 0f
        val room = Showroom { Stand(dark = true) { Column(Modifier.width(400.dp).verticalScroll(rememberScrollState())) {
            Box(Modifier.onGloballyPositioned { bottom = it.boundsInRoot().bottom }) { EffortPanel(rememberEffortState(levels, chosen) { chosen = it }, "Effort") }
            Box(Modifier.width(400.dp).then(Modifier.fillMaxSize()))
        } } }
        room.millis(300); felt.clear()
        val y = bottom - 70f
        fun x(share: Float) = 92f + 616f * share
        room.finger(x(0f) to y, x(1f) to y, steps = 60)
        assertEquals("Max", chosen)
        assertEquals(List(4) { Feel.Level }, felt.map { it.feel })
        val up = felt.map { it.firm }.also { felt.clear() }
        assertTrue("$up", up.zipWithNext().all { (a, b) -> b > a })
        room.finger(x(1f) to y, x(0f) to y, steps = 60)
        val down = felt.map { it.firm }.also { felt.clear() }
        assertTrue("$down", down.size == 4 && down.zipWithNext().all { (a, b) -> b < a })
        assertTrue("clearly stronger at the top", up.last() > down.last() * 3)
        // Pushed on past the end it is a wall, once.
        room.finger(x(0.05f) to y, x(-0.12f) to y, x(-0.13f) to y)
        assertEquals(listOf(Feel.End), feels())
        // A finger that scrolls over it changes nothing and feels nothing.
        room.finger(x(0.6f) to y, x(0.62f) to y - 220f)
        assertEquals("Low", chosen)
        assertEquals(emptyList<Feel>(), feels())
        room.end()
    }

    @Test
    fun `the white bar is felt once for each choice it reaches`() {
        var chosen by mutableIntStateOf(0)
        var row by mutableIntStateOf(0)
        var on by mutableStateOf(false)
        val at = HashMap<String, Pair<Float, Float>>()
        fun spot(name: String) = Modifier.onGloballyPositioned { at[name] = it.boundsInRoot().center.let { center -> center.x to center.y } }
        val room = Showroom { Stand(dark = true) { Column(Modifier.width(400.dp)) {
            Segments(listOf("One", "Two", "Three"), chosen, spot("group")) { chosen = it }
            Rows { for (index in 0..2) ValueRow("Row $index", modifier = spot("row$index"), chosen = row == index) { row = index } }
            Rows { ToggleRow("On or off", on, spot("toggle")) { on = it } }
        } } }
        room.millis(300); feels()
        val y = at.getValue("group").second
        room.finger(400f to y, steps = 0)
        assertEquals(1, chosen); assertEquals("a tap", listOf(Feel.Tick), feels())
        room.finger(400f to y, steps = 0)
        assertEquals("what is chosen already", emptyList<Feel>(), feels())
        room.finger(400f to y, 120f to y)
        assertEquals(0, chosen); assertEquals("slid to the next", listOf(Feel.Tick), feels())
        chosen = 2; room.millis(500)
        assertEquals("chosen by somebody else", emptyList<Feel>(), feels())
        room.finger(at.getValue("row2"), steps = 0)
        assertEquals(2, row); assertEquals("a row", listOf(Feel.Tick), feels())
        room.finger(at.getValue("toggle"), steps = 0)
        assertTrue(on); assertEquals("on or off", listOf(Feel.Tick), feels())
        room.end()
    }

    @Test
    fun `marks of a ruler are light, whole ones firmer and its end firm`() {
        var index by mutableIntStateOf(6)
        val scale = Scale(9, { it }, { if (it % 4 == 0) Mark.Whole else Mark.Small }, { null })
        val room = Showroom { Stand(dark = true) { Box(Modifier.width(400.dp)) { Ruler(scale, index, describe = { "$it" }) { index = it } } } }
        room.millis(300); feels()
        room.finger(400f to 30f, 700f to 30f, steps = 90)
        assertEquals(0, index)
        val all = feels()
        assertEquals("$all", Feel.End, all.last())
        assertEquals("$all", 1, all.count { it == Feel.End })
        assertTrue("$all", Feel.WholeMark in all && Feel.Mark in all)
        assertTrue(Feel.Mark.beats[0].let { it.strength * it.grain.weight } < Feel.WholeMark.beats[0].let { it.strength * it.grain.weight })
        room.end()
    }

    @Test
    fun `words that arrive are at most eight a second, uneven, and still where the text is still`() {
        val said = "The tests pass now. Next I look at how the totals are rounded, because two of them differ by a cent and nobody noticed. "
        val rhythm = WordRhythm()
        val beats = mutableListOf<WordRhythm.Word>()
        var text = ""
        var now = 0L
        // It comes in pieces that cut words, for six seconds, then pauses for two, and goes on.
        for (piece in said.repeat(3).chunked(7)) { text += piece; now += 110; beats += rhythm.take(text, now) }
        val paused = now
        now += 2_000
        beats += rhythm.take(text, now)
        text += "And there is more of it. "
        beats += rhythm.take(text, now)
        val times = beats.map { it.at }
        val gaps = times.zipWithNext { a, b -> b - a }
        assertTrue("$gaps", gaps.min() >= 125)
        for (start in times) assertTrue(times.count { it in start until start + 1_000 } <= 8)
        assertTrue("uneven: $gaps", gaps.toSet().size > 6)
        assertTrue("strengths differ", beats.map { it.strength }.toSet().size > 4)
        assertTrue("nothing while the text pauses", times.none { it in paused + 700 until paused + 2_000 })
        // A whole page at once is a moment and not a minute.
        val page = WordRhythm().take(said.repeat(30), 0)
        assertTrue("${page.size}", page.size in 2..5 && page.last().at <= 420)
        // Half a word waits for its other half. A language without spaces has its beats, too.
        val halves = WordRhythm()
        assertEquals(0, halves.take("Roun", 0).size)
        assertEquals(1, halves.take("Rounding ", 60).size)
        assertTrue(WordRhythm().take("合計の丸め方を確認します。", 0).size >= 2)
        // What was there before is not told again.
        assertEquals(0, WordRhythm(said.length).take(said, 0).size)
    }

    @Test
    fun `the motor gets it as a touch, and a phone without a fine one does what it can`() {
        val app = RuntimeEnvironment.getApplication()
        val motor = shadowOf(app.getSystemService(Vibrator::class.java))
        Haptics.listener = null
        motor.setSupportedPrimitives(listOf(Composition.PRIMITIVE_LOW_TICK, Composition.PRIMITIVE_TICK, Composition.PRIMITIVE_CLICK))
        Haptics.able = null
        val view = View(app)
        fun wait(done: () -> Boolean) { val end = System.nanoTime() + 3_000_000_000; while (!done() && System.nanoTime() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) } }
        Haptics.level(view, 0f, endless = true); shadowOf(Looper.getMainLooper()).idle()
        wait { motor.primitiveSegmentsInPrimitiveEffects.isNotEmpty() }
        assertEquals("without the beat it does not know", 1, motor.primitiveSegmentsInPrimitiveEffects.size)
        assertEquals(VibrationAttributes.USAGE_TOUCH, (motor.vibrationAttributesFromLastVibration as VibrationAttributes).usage)
        motor.setSupportedPrimitives(emptyList())
        Haptics.able = null
        pass(100)
        var instead = -1
        val plain = object : View(app) {
            override fun performHapticFeedback(feedbackConstant: Int): Boolean { instead = feedbackConstant; return true }
            override fun post(action: Runnable?): Boolean = android.os.Handler(Looper.getMainLooper()).post(action!!)
        }
        Haptics.reject(plain); shadowOf(Looper.getMainLooper()).idle()
        wait { instead != -1 }
        assertEquals(android.view.HapticFeedbackConstants.REJECT, instead)
        Haptics.able = null
    }
}
