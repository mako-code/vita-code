package dev.mako.vita.code.thread

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.WorkflowQuestion
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The questions of a run while something else is on its way to its computer. One test, since Compose keeps one dispatcher for each process. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkflowAnswersTest {
    private fun question(name: String, vararg choices: String) =
        WorkflowQuestion("run", name, WireJson.parseToJsonElement("""{"title":"$name?","choices":[${choices.joinToString { "\"$it\"" }}]}"""), askedAt = 1)

    @Test fun `an answer goes out while another one is still on its way`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            lateinit var act: WorkflowActs
            var drawn by mutableIntStateOf(0)
            stage.over = {
                act = rememberWorkflowActs(stage.host.connection)
                key(drawn) { Column { listOf(question("Ship it", "Ship", "Wait"), question("Tell them", "Tell", "Keep quiet")).forEach { WorkflowQuestionCard(it, stage.host.connection, act, null, {}, { null }) } } }
            }
            assertTrue(stage.sees("Ship"))
            val slow = CompletableDeferred<Unit>()
            act.run { slow.await() }
            stage.turn(100)
            // This computer is not connected, so an answer that goes out comes back at once with words about it.
            stage.tap("Tell", wait = 0)
            stage.tap("Tell")
            assertEquals("it was sent once, however often it was touched, and what came of it is said", 1, stage.toasts.size)
            assertFalse("${stage.words()}", stage.words().any { "Sending" in it })
            assertTrue("the first one is still on its way", act.busy)
            act.run { error("one at a time") }
            slow.complete(Unit)
            stage.turn(200)
            assertFalse(act.busy)
            stage.tap("Ship")
            assertEquals(2, stage.toasts.size)
            act.answers["Tell them:1"] = "Tell"
            drawn++
            stage.turn(200)
            assertEquals("a card that is drawn anew still says what is on its way, and only the asked one", listOf(true, false), listOf("Tell", "Ship").map { choice -> stage.words().any { "Sending" in it && choice in it } })
        } finally {
            stage.end()
        }
    }
}
