package dev.mako.vita.code.thread

import android.os.SystemClock
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.code.ui.motion.Below
import dev.mako.vita.code.ui.motion.Beneath
import dev.mako.vita.code.ui.motion.Drifter
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The ring of the step that runs, and the light on its words, go on under the window only while their row is whole. A hole does not reach through a row that is dimmed, tinted or fading. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StepBelowTest {
    private val stage by lazy { ThreadStage() }

    /** What was last shown under the window, and whether it still is. */
    private var many = 0
    private var shown = false
    private val easel = object : Beneath {
        override val ready = true
        override fun open(all: List<Drifter>): Boolean { many = all.size; shown = true; return true }
        override fun show(all: List<Drifter>, at: Long) = Unit
        override fun close() { shown = false }
        override fun end() = Unit
    }

    @After fun close() = stage.end()

    private fun ThreadStage.waits(under: Boolean, ms: Int = 12_000): Boolean {
        // View.draw() alone skips the window’s pre-draw callback. Below checks there
        // whether its overlay still belongs on screen before the window is drawn.
        repeat(ms / 60) {
            if (shown == under) return true
            if (!root.viewTreeObserver.dispatchOnPreDraw()) seen(0.1f)
            turn(60)
        }
        return shown == under
    }

    /** How long nothing is under the window after [act], on the clock of the phone. */
    private fun ThreadStage.away(act: () -> Unit): Long {
        act()
        assertTrue("it goes back into the window", waits(under = false))
        val from = SystemClock.uptimeMillis()
        assertTrue("and under it again", waits(under = true))
        return (SystemClock.uptimeMillis() - from).also { println("~~ away for $it ms") }
    }

    @Test
    fun `a step goes under the window only while its row is whole`() = with(stage) {
        below = Below(root, { SystemClock.uptimeMillis() * 1_000_000 }) { easel }.apply { follow() }
        val script = Script.working()
        show(Script.shell(), script.state())
        assertTrue("it goes on under the window", waits(under = true))
        assertTrue("its ring and the light on its words, $many", many >= 2)

        phase(ThreadPhase.Saved)
        turn(2_600)
        assertFalse("the rows are dimmed while the chat catches up", shown)
        phase(ThreadPhase.Live)
        assertTrue("and whole again", waits(under = true))

        // Tinted for 1.6 seconds after a jump to it.
        val tinted = away { OpenChat.of(host.key)!!.jump(script.state().rows.last().item.id) }
        assertTrue("the row is tinted after a jump, and it stayed away for $tinted ms", tinted in 1_600..6_000)

        // For 0.9 seconds rows may come, go and move, and fade while they do.
        val moving = away { tap("5 earlier steps", wait = 0) }
        assertTrue("rows make room, and it stayed away for $moving ms", moving in 950..5_000)
    }
}
