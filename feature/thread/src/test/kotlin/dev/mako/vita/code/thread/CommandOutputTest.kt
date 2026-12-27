package dev.mako.vita.code.thread

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.protocol.TurnItem
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The live output of a command. Each test has its own class, since Compose keeps one dispatcher for each process. */
abstract class CommandOutputTest {
    protected val stream = "orchestration.subscribeCommandOutput"

    internal fun ThreadStage.until(what: String, now: () -> Boolean) {
        repeat(300) { if (now()) return; turn(30) }
        error("never $what: ${words()}")
    }

    protected fun frame(text: String) = buildJsonObject { put("kind", "append"); put("text", text); put("running", true) }
    protected val item = TurnItem("run", "command_execution", "t", "r1", ordinal = 9, status = "running", input = JsonPrimitive("make"), startedAt = 1, updatedAt = 1)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RefusedOutputTest : CommandOutputTest() {
    @Test
    fun `a refused stream is said and thrown at nobody`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script().apply { Script.question(this) }.state())
            val line = PlayedLine(stage.host.connection, """{"commandOutputStreaming":true}""")
            val scope = CoroutineScope(Dispatchers.Default)
            fun reads(): Pair<MutableList<Printed>, kotlinx.coroutines.Deferred<Throwable?>> {
                val got = CopyOnWriteArrayList<Printed>()
                return got to scope.async { runCatching { stage.host.output(item, "t").collect { got += it } }.exceptionOrNull() }
            }

            // At the start: what the computer has kept of the step is asked for instead, and that it has nothing is said.
            val (first, over) = reads()
            stage.until("asked for it") { line.asked(stream).size == 1 }
            line.refuse(line.asked(stream)[0], "No such command.")
            stage.until("went on") { over.isCompleted || line.asked("orchestration.getTurnItem").isNotEmpty() }
            line.asked("orchestration.getTurnItem").firstOrNull()?.let { line.refuse(it, "No such command.") }
            stage.until("came to an end") { over.isCompleted }
            assertNull("nothing is thrown at the page", over.getCompleted())
            assertTrue(first.last().failed)
            assertTrue(first.last().note.orEmpty(), "No such command." in first.last().note.orEmpty())

            // In the middle: what was printed is still known, and why it does not go on is said.
            val (second, late) = reads()
            stage.until("asked again") { line.asked(stream).size == 2 }
            line.tell(line.asked(stream)[1], frame("one\ntwo"))
            stage.until("printed") { second.lastOrNull()?.lines?.size == 2 }
            line.refuse(line.asked(stream)[1], "Lost the thread's event stream.")
            stage.until("came to an end") { late.isCompleted }
            assertNull("nothing is thrown at the page", late.getCompleted())
            assertTrue(second.last().failed)
            assertEquals(listOf("one", "two"), second.last().lines.map { it.text })
            scope.cancel()
        } finally {
            stage.end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LongOutputTest : CommandOutputTest() {
    @Test
    fun `a line that is read stays where it is while more is printed than is kept`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script().apply { Script.question(this) }.state())
            val line = PlayedLine(stage.host.connection, """{"commandOutputStreaming":true}""")
            stage.over = { CommandOutput(stage.host, item, "t") }
            stage.until("asked by the page") { line.asked(stream).size == 1 }
            val asked = line.asked(stream)[0]
            line.tell(asked, frame((1..3_200).joinToString("") { "line $it\n" }))
            stage.until("shown") { "line 3200" in stage.words() }
            stage.scroll(-1_500f)
            val read = stage.words().filter { it.startsWith("line ") }.let { it[it.size / 2] }
            val place = stage.places(read).single()
            for (more in listOf(1, 1, 5, 400)) {
                val last = "more $more ${System.nanoTime()}"
                line.tell(asked, frame((1..more).joinToString("") { "$last\n" }))
                stage.turn(500)
                assertEquals("after $more more lines", place, stage.places(read).singleOrNull())
            }
        } finally {
            stage.end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EndedOutputTest : CommandOutputTest() {
    @Test
    fun `a line that is read stays where it is when the command ends`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script().apply { Script.question(this) }.state())
            val line = PlayedLine(stage.host.connection, """{"commandOutputStreaming":true}""")
            var step by mutableStateOf(item)
            stage.over = { CommandOutput(stage.host, step, "t") }
            stage.until("asked by the page") { line.asked(stream).size == 1 }
            // A few more than are kept, so that a line and the one that takes its number are near each other.
            val all = (1..3_030).joinToString("") { "line $it\n" }
            line.tell(line.asked(stream)[0], frame(all))
            stage.until("shown") { "line 3030" in stage.words() }
            stage.scroll(-1_500f)
            val read = stage.words().filter { it.startsWith("line ") }.let { it[it.size / 2] }
            val place = stage.places(read).single()
            step = item.copy(status = "completed", output = JsonPrimitive(all))
            stage.turn(900)
            assertEquals(place, stage.places(read).singleOrNull())
        } finally {
            stage.end()
        }
    }
}
