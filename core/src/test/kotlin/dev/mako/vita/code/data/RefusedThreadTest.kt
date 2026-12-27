package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.protocol.ThreadState
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Cards and pages follow a thread that the computer refuses. Nobody around them catches what goes wrong there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RefusedThreadTest {
    private val folder = Files.createTempDirectory("refused").toFile()
    private val computer = LogComputer()
    private val phone = LogPhone(computer, folder).also { it.connection.start() }

    @After
    fun close() {
        phone.close()
        computer.close()
        folder.deleteRecursively()
    }

    private fun run(block: suspend CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Default, block)

    @Test
    fun `a thread that was deleted at the computer ends quietly`() = run {
        computer.write("a", "hello")
        phone.online()
        val states = withTimeout(10_000) { phone.connection.thread("deleted").toList() }
        assertFalse("nothing is live there", states.any { it.live })
        assertEquals(-1L, states.last().sequence)
    }

    @Test
    fun `a thread goes on after the computer gave up its stream, and after it could not be read for a while`() = run {
        computer.write("a", "one")
        phone.online()
        var seen = ThreadState()
        val following = phone.scope.async { phone.connection.thread("a").collect { seen = it } }
        phone.until("the first words") { seen.live && seen.messages.map { it.text } == listOf("one") }
        computer.trouble = 3
        computer.giveUp("a", "The live event buffer is full. Resume from the last received sequence.")
        phone.scope.launch { computer.write("a", "two") }
        phone.until("what came after it") { seen.messages.map { it.text } == listOf("one", "two") && computer.trouble == 0 }
        assertTrue(following.isActive)
        following.cancel()
    }
}
