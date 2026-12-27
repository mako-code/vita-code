package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.protocol.FoldTurns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** An older answer brings out what can be done with it for somebody who uses switches or a keyboard, not only for a finger. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OlderAnswerTest {
    @Test
    fun `an older answer can be chosen`() {
        val stage = ThreadStage()
        try {
            stage.graph.prefs[DevicePrefs.foldTurns] = FoldTurns.Never
            stage.show(Script.shell(), Script().apply {
                turn("One"); say("The older answer."); done()
                turn("Two"); say("The newest answer."); done()
            }.state())
            fun rows() = stage.words().count { it == "More about this answer" }
            assertEquals("only the newest has its actions", 1, rows())
            assertNull("which need no way to them", stage.told("The newest answer.").third)
            assertEquals("More about this answer", stage.told("The older answer.").third)
            stage.tap("The older answer.", wait = 1_500)
            assertEquals(2, rows())
        } finally {
            stage.end()
        }
    }
}
