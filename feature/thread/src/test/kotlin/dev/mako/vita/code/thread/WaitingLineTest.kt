package dev.mako.vita.code.thread

import androidx.compose.ui.graphics.toArgb
import dev.mako.vita.protocol.RuntimeRequest
import dev.mako.vita.protocol.ThreadState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The last line of a conversation while an agent waits for an answer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WaitingLineTest {
    private val stage by lazy { ThreadStage() }

    @After fun close() = stage.end()

    /** What is in the middle of the dot beside [words]. The ring of work is empty there, the one of waiting has its point. */
    private fun ThreadStage.point(words: String): Int {
        val at = places(words).last { it.width > 1f }
        val dp = 420 / 160f
        return seen().getPixel((33.5f * dp).toInt(), at.center.y.toInt())
    }

    /** Whether [color] is the ground, but for the glow of a light that runs by. */
    private fun ThreadStage.empty(color: Int): Boolean = colors.ground.toArgb().let { ground -> listOf(0, 8, 16).all { kotlin.math.abs((color shr it and 0xFF) - (ground shr it and 0xFF)) < 40 } }

    @Test
    fun `an agent that asks something does not look at work`() = with(stage) {
        fun script(begins: Script.() -> Unit = {}) = Script().apply { turn("Ask me which color I prefer"); begins(); read("which color", "running") }.state()
        fun asks(state: ThreadState) = state.copy(requests = listOf(RuntimeRequest("q", "user_input", "pending", createdAt = 1)))

        // At work the ring is empty and time counts.
        show(Script.shell(), script())
        val going = "Reading which color"
        assertTrue("${words()}", sees(going)); assertTrue("the ring is empty", empty(point(going)))
        val time = Regex("(\\d+m )?\\d+s")
        assertTrue("${words()}", words().any(time::matches))

        // The question is the only step, comes after others, or nothing stands for it at all.
        val alone = asks(script())
        for ((name, state) in listOf("alone" to alone, "after" to asks(script { ran("ls", "Look around") }), "none" to asks(Script().apply { turn("Ask me"); say("One question first.") }.state()))) {
            show(Script.shell(), state)
            assertTrue("$name: ${words()}", sees("Waiting for you")); turn(500); shot("waits-$name")
            assertFalse("$name: the point of the ring", empty(point("Waiting for you")))
            assertFalse("$name: no time counts: ${words()}", words().any(time::matches))
            val before = point("Waiting for you"); turn(700)
            assertEquals("$name: it stands still", before, point("Waiting for you"))
        }

        // Answered, it works again.
        show(Script.shell(), alone); assertTrue(sees("Waiting for you"))
        state(script()); assertTrue(sees(going)); assertTrue("the ring is empty", empty(point(going)))
    }
}
