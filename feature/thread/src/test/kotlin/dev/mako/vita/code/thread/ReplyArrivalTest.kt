package dev.mako.vita.code.thread

import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.ui.Feel
import dev.mako.vita.code.ui.Haptics
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReplyArrivalTest {
    @Test fun `a completed reply between two samples is felt once and history stays quiet`() {
        val stage = ThreadStage()
        var words = 0
        Haptics.listener = { feel, _ -> if (feel == Feel.Word) words++ }
        try {
            val script = Script().apply {
                turn("What changed?")
                say("The app now searches locally.")
                done()
            }
            stage.show(Script.shell(), script.state())
            assertEquals(0, words)
            script.turn("How did you check?")
            stage.state(script.state())
            script.say("I ran the tests. All of them passed.\n\nThe checks covered both offline and online search.")
            script.done()
            stage.state(script.state())
            stage.turn(900)
            stage.shot("conversation-bubbles")
            assertTrue(stage.words().toString(), stage.sees { "The checks covered" in it })
            assertTrue("expected bounded word beats, got $words", words in 1..4)
            val then = words
            stage.host.graph.prefs[DevicePrefs.chatBubbles] = false
            stage.turn(700)
            stage.shot("conversation-plain")
            assertEquals(then, words)
        } finally {
            Haptics.listener = null
            stage.end()
        }
    }
}
