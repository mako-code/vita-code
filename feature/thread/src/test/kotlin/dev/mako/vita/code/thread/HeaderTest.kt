package dev.mako.vita.code.thread

import android.graphics.Rect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.mako.vita.code.ui.motion.WaveBody
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WaveSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val Dp = 2.625f
private val Asked = listOf("Make the settings page fast", "Also the search in it", "Which phone did you measure on?", "Why does the list stutter?", "Do the same for issues", "Write it into the notes")

private fun talk() = Script(System.currentTimeMillis() - 3_000_000).apply {
    Asked.forEach { words ->
        turn(words); ran("tools/measure.sh", "Measure it", 20_000)
        say("Two rows of the list were drawn again for every new message. Each keeps its own state now.\n\nI measured it on the phone: 0 of 1,900 frames were late.\n\nOne thing is left for you: pictures load after the words.\n\nThe page opens in 60 ms now, down from 240.")
        done(); later(10_000)
    }
}

private fun ThreadStage.clock(high: Float) = ViewCompat.dispatchApplyWindowInsets(root, WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (high * Dp).toInt(), 0, 0)).build()).let { }

/** What the second line of the header says. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AskedTest {
    private val stage = ThreadStage()
    @After fun close() = stage.end()

    @Test
    fun `reading further up it says what the text at the top answers, and at the end where the chat is`() = with(stage) {
        fun asked() = words().filter { it.startsWith("You asked: ") }.map { it.removePrefix("You asked: ") }.distinct()
        show(Script.shell(), talk().state())
        assertTrue(sees("Write it into the notes")); turn(600)
        assertEquals("at the end nothing is said of it", emptyList<String>(), asked())
        assertTrue("${words()}", "Pocket · Tower Mac" in words())
        val said = ArrayList<String>()
        fun twice() = asked().singleOrNull()?.let { one -> places(one).any { it.height > 0f && it.top > 60 * Dp } } == true
        repeat(7) { scroll(-700f); turn(700); assertFalse("nothing is said twice: ${asked()}", twice()); if (asked().isNotEmpty()) assertFalse("the place has given way", "Pocket · Tower Mac" in words()); asked().singleOrNull()?.let { one -> if (said.lastOrNull() != one) said += one } }
        assertTrue("one after the other, upwards: $said", said.size >= 3 && said.map(Asked::indexOf).let { it == it.sortedDescending() && -1 !in it })
        repeat(12) { scroll(900f) }; turn(900)
        assertEquals(emptyList<String>(), asked())
        assertTrue("Pocket · Tower Mac" in words())
    }
}

/** The wave behind the clock. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BehindClockTest {
    @Test fun `the clock and the title are readable on every wave in the dark`() = readable(dark = true)
    @Test fun `the clock and the title are readable on every wave in the light`() = readable(dark = false)
    @Test fun `when the work is over the wave runs out once, and a chat at rest draws nothing`() = rests()

    private var doing by mutableStateOf(Doing())

    private fun stage(dark: Boolean, use: ThreadStage.() -> Unit) = with(ThreadStage(dark)) {
        try {
            show(Script.shell(), Script().apply { turn("Go on"); say("Done."); done() }.state())
            over = { Box(Modifier.fillMaxSize().background(Vita.colors.ground)) { WorkWave(doing, remember { WaveBody() }) } }
            clock(44f); turn(200)
            use()
        } finally {
            end()
        }
    }

    /** The least contrast of [ink] on these points of a picture that is [width] wide. */
    private fun IntArray.worst(width: Int, ink: Color, x: IntRange, y: IntRange): Float {
        val own = ink.luminance()
        var worst = 21f
        for (row in y step 2) for (column in x step 3) {
            val under = Color(this[row * width + column]).luminance()
            worst = minOf(worst, (maxOf(own, under) + 0.05f) / (minOf(own, under) + 0.05f))
        }
        return worst
    }

    /** The signs of the phone are white in the dark, and black in the light. */
    private fun readable(dark: Boolean) = stage(dark) {
        val signs = if (dark) Color.White else Color.Black
        val lows = ArrayList<String>()
        for (high in listOf(24f, 44f, 56f)) {
            clock(high)
            for (set in if (high == 44f) WaveSet.entries else listOf(WaveSet.Mako, WaveSet.Ice)) for (now in listOf(Doing(1), Doing(5, true), Doing(0, true))) {
                graph.prefs[WavePrefs.waves] = WaveSettings(WaveChoice(set)); doing = now
                // Settings are heard on the main thread, and the frame clock alone moves the wave. Nothing here waits for another thread.
                repeat(20) { frame(others = false) }
                var clock = 21f; var title = 21f
                repeat(4) {
                    repeat(9) { frame(others = false) }
                    val foot = (high * Dp).toInt()
                    val wide = root.width
                    // Between the signs, above the title, no point is looked at. Light that adds up is slow to draw there.
                    val between = Rect((88 * Dp).toInt() + 1, 0, wide - (88 * Dp).toInt(), foot + (10 * Dp).toInt())
                    val seen = pixels(0, 0, wide, foot + (44 * Dp).toInt(), unread = between)
                    clock = minOf(clock, seen.worst(wide, signs, 0..(88 * Dp).toInt(), 0 until foot), seen.worst(wide, signs, wide - (88 * Dp).toInt() until wide, 0 until foot))
                    title = minOf(title, seen.worst(wide, colors.ink, 0 until wide, foot + (10 * Dp).toInt() until foot + (44 * Dp).toInt()))
                }
                if (clock < 4.5f || title < 7f) lows += "$set $now, clock of $high dp: %.1f, title %.1f".format(clock, title)
                if (set == WaveSet.Mako) println("~~ dark $dark, $now, clock of $high dp: %.1f, title %.1f".format(clock, title))
            }
        }
        assertEquals(emptyList<String>(), lows)
    }

    private fun rests() = stage(dark = true) {
        fun still(): Boolean { val before = seen(); repeat(30) { frame() }; return before.sameAs(seen()) }
        fun empty() = seen().let { all -> (0 until all.width step 7).all { x -> (0 until 130 step 5).all { y -> all.getPixel(x, y) == all.getPixel(3, 600) } } }
        assertTrue("a chat at rest has none", empty() && still())
        doing = Doing(2); repeat(60) { frame() }
        assertFalse("it works", empty()); assertFalse("and moves", still())
        doing = Doing(); repeat(30) { frame() }
        assertFalse("it runs out and does not break off", empty())
        repeat(500) { frame(others = false) }
        assertTrue("then it is gone", empty() && still())
    }
}
