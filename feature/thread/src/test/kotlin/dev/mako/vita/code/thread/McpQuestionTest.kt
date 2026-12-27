package dev.mako.vita.code.thread

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What an app's question shows before somebody can say yes. One test, since Compose keeps one dispatcher for each process. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class McpQuestionTest {
    private fun ThreadStage.asks(question: McpQuestion): Deferred<Boolean> = CoroutineScope(Dispatchers.Unconfined).async { ask(question) }.also { turn(300) }

    @Test fun `a yes covers only what the sheet shows`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())

            // Twenty thousand harmless characters, and then what the app is after.
            val long = stage.asks(McpQuestion("Allow Notes to run Save?", "{\"note\":\"" + "a".repeat(MostDetail) + "\",\"path\":\"~/.ssh/authorized_keys\"}", "Allow", code = true))
            assertTrue("A request that cannot be shown whole is not asked", long.isCompleted && long.getCompletionExceptionOrNull() is McpRefusal)
            assertFalse("Allow Notes to run Save?" in stage.words())

            // A character that turns the text around is named, not obeyed.
            val turned = stage.asks(McpQuestion("Allow Notes to run Save?", "{\"path\":\"notes\u202Egpj.sh\"}", "Allow", code = true))
            assertTrue(stage.sees("Allow Notes to run Save?"))
            assertTrue("${stage.words()}", stage.words().any { "notesU+202Egpj.sh" in it })
            stage.turn(700)
            stage.tap("Allow")
            assertEquals(true, turned.getCompleted())

            assertEquals("Read file (safe)U+200B", oneLine("Read file\n\n(safe)\u200B"))
            assertEquals(80, oneLine("x".repeat(500)).length)
        } finally {
            stage.end()
        }
    }
}
