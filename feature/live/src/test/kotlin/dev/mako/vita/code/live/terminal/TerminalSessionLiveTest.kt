package dev.mako.vita.code.live.terminal

import android.app.Application
import dev.mako.vita.code.live.LiveMachine
import dev.mako.vita.protocol.ProjectScript
import dev.mako.vita.protocol.TerminalGrid
import dev.mako.vita.protocol.TerminalLaunch
import dev.mako.vita.protocol.scriptLaunch
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Runs real shells the way the screen does, when VITA_TEST_URL and VITA_TEST_CODES are set. It also needs VITA_TERMINAL_LIB, the emulator built for this computer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalSessionLiveTest {
    @Test
    fun `a script gets its project, and an ended shell starts again as it was`() = LiveMachine().use { machine ->
        val library = System.getenv("VITA_TERMINAL_LIB")
        assumeTrue(library != null)
        System.setProperty("vita.terminal.library", library)
        runBlocking(Dispatchers.Default) {
            val connection = machine.connect()
            val thread = connection.shell.value.threads.values.first()
            val root = connection.shell.value.projects.getValue(thread.projectId).workspaceRoot
            val id = "term-1-${UUID.randomUUID()}"
            val memory = TerminalMemory()
            val exits = AtomicInteger()
            fun session(terminal: String, memory: TerminalMemory) =
                TerminalSession(connection, thread.id, terminal, memory, machine.scope, onExit = { exits.incrementAndGet() }, onRestart = {}).also { it.emulator.resize(200, 12, 10, 20) }
            suspend fun reads(memory: TerminalMemory, text: String) = try {
                withTimeout(15_000) {
                    while (text !in memory.emulator.frame?.visibleText().orEmpty().replace("\n", "")) {
                        memory.emulator.drew()
                        delay(30)
                    }
                }
            } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
                throw AssertionError("no \"$text\" in ${memory.state.value.status}:\n${memory.emulator.frame?.visibleText()}", error)
            }
            try {
                withTimeout(80_000) {
                    val script = scriptLaunch(ProjectScript("check", "Check", "echo \"in=\$T3CODE_PROJECT_ROOT size=\$(stty size)\""), root, null)
                    val first = session(id, memory)
                    first.measured(TerminalGrid(200, 12))
                    val running = launch { first.operate(script, scripted = true) }
                    reads(memory, "in=$root size=12 200")
                    assertEquals(0, exits.get())
                    running.cancel()
                    running.join()

                    // It ends while nobody looks. Opening it again starts it in the same place, with the same values.
                    delay(300)
                    connection.call("terminal.write", buildJsonObject { put("threadId", thread.id); put("terminalId", id); put("data", "exit\r") })
                    delay(1_500)
                    val again = session(id, memory)
                    again.measured(TerminalGrid(200, 12))
                    val second = launch { again.operate(script.copy(input = null), scripted = false) }
                    delay(500)
                    again.state.first { it.running }
                    assertEquals(0, exits.get())
                    delay(500)
                    again.write("echo \"again=\$T3CODE_PROJECT_ROOT at=\$PWD\"\r")
                    reads(memory, "again=$root at=$root")

                    // Ending it while it is on screen leaves the screen.
                    again.write("exit\r")
                    while (exits.get() == 0) delay(30)
                    second.cancel()
                    second.join()

                    // A folder that is not there
                    val lost = TerminalMemory()
                    val bad = session("$id-lost", lost)
                    bad.measured(TerminalGrid(80, 12))
                    val failing = launch { bad.operate(TerminalLaunch("$root/not-here", null), scripted = false) }
                    var told: String? = null
                    while (told == null) {
                        told = bad.refusal.value ?: bad.state.value.error
                        delay(30)
                    }
                    assertEquals("The folder $root/not-here is gone. Restore it, then try again.", told)
                    failing.cancel()
                }
            } finally {
                for (terminal in listOf(id, "$id-lost")) runCatching {
                    connection.call("terminal.close", buildJsonObject { put("threadId", thread.id); put("terminalId", terminal); put("deleteHistory", true) })
                }
            }
        }
    }
}
