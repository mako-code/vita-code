package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.code.ui.Feel
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.protocol.ThreadState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val Began = System.currentTimeMillis() - 60_000

private fun chat(parts: Int, ends: Boolean = false) = Script(Began).apply {
    turn("Go on")
    say((1..parts).joinToString("\n\n") { "Part $it goes on for a while, so that a few of them fill the whole page and more than that." }, streaming = !ends)
    if (ends) done()
}.state()

/** How many blocks the lines were made of last. */
private fun ThreadStage.made() = FeedModel(host).view.value.lines.count { it is Line.Block }

/** They are worked out on another thread, which can be slow. */
private fun ThreadStage.until(parts: Int) {
    val end = System.currentTimeMillis() + 15_000
    while (made() != parts && System.currentTimeMillis() < end) turn(30)
    assertEquals(parts, made())
}

/** A chat whose agent goes on while a whole page lies on it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoveredChatTest {
    private val stage = ThreadStage()
    @After fun close() { Haptics.listener = null; stage.end() }

    @Test fun `its lines stand still, and are where they belong as soon as any of it is seen`() = with(stage) {
        bar = true
        val felt = ArrayList<Feel>()
        Haptics.listener = { feel, _ -> felt += feel }
        show(Script.shell(), chat(3))
        until(3)
        state(chat(4)); assertEquals("in front it goes on", 4, made())
        pages.push(Unit); turn(1_500)
        for (parts in 5..30) state(chat(parts), wait = 40)
        turn(500)
        assertEquals("nobody sees it", 4, made())
        state(chat(31, ends = true))
        assertEquals("nor its end", 4, made())
        felt.clear()
        pages.pop()
        val last = "Part 31 goes on for a while, so that a few of them fill the whole page and more than that."
        val tops = ArrayList<Float>()
        repeat(150) { frame(); places(last).lastOrNull()?.let { tops += it.top } }
        assertEquals(31, made())
        assertTrue("its end is there", tops.isNotEmpty())
        // The page itself rises by 18 dp as it comes back.
        assertTrue("and nothing has a way to go: $tops", tops.max() - tops.min() < 60f)
        assertTrue("what ended out of sight is not felt: $felt", Feel.Arrive !in felt)
    }
}

/** The same for one that nobody has seen yet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoveredFromStartTest {
    private val stage = ThreadStage()
    @After fun close() = stage.end()

    @Test fun `one that begins beneath a page is there on the way back`() = with(stage) {
        bar = true
        begin(Script.shell(), ThreadState(), ThreadPhase.Opening)
        turn(100)
        pages.push(Unit); turn(1_500)
        state(chat(3), wait = 1_500)
        until(3)
        state(chat(5), wait = 1_000)
        assertEquals("and then it rests", 3, made())
        pages.pop()
        until(5)
    }
}
