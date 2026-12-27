package dev.mako.vita.code.live.terminal

import dev.mako.vita.protocol.PasteEnd
import dev.mako.vita.protocol.PasteStart
import dev.mako.vita.protocol.TerminalWriteMax
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalWriterTest {
    private val sent = ArrayList<WritePart>()
    private var gate: CompletableDeferred<Boolean>? = null

    private fun run(block: suspend (TerminalWriter) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val writer = TerminalWriter(scope) { part ->
            sent += part
            gate?.await() ?: true
        }
        writer.reset(true)
        block(writer)
        repeat(20) { yield() }
        scope.coroutineContext[Job]!!.cancel()
    }

    private val long = "x".repeat(TerminalWriteMax * 2 + 1)

    @Test
    fun `sends keys at once and in order`() = run { writer ->
        "abc".forEach { writer.write(it.toString()) }
        assertEquals(listOf("a", "b", "c"), sent.map { it.data })
    }

    @Test
    fun `keeps keys behind a long paste and lets an interrupt through`() = run { writer ->
        gate = CompletableDeferred()
        writer.paste({ long }, { false })
        repeat(5) { yield() }
        writer.write("later")
        assertEquals(listOf("start"), sent.map { it.phase })
        writer.write("\u0003")
        assertEquals("\u0003", sent.last().data)
        gate!!.complete(true)
        repeat(20) { yield() }
        // The rest of the paste and the key behind it are gone, and the machine is told so.
        assertEquals(listOf("start", null, "abort"), sent.map { it.phase })
        assertEquals("", sent.last().data)
    }

    @Test
    fun `marks a long paste for programs that ask`() = run { writer ->
        writer.paste({ long }, { true })
        repeat(20) { yield() }
        assertEquals(listOf("start", "continue", "end"), sent.map { it.phase })
        assertEquals(true, sent.all { it.bracketed })
        assertEquals(PasteStart + long + PasteEnd, sent.joinToString("") { it.data })
    }

    @Test
    fun `drops a paste when the shell or the clipboard moved on`() = run { writer ->
        val clipboard = CompletableDeferred<String>()
        writer.paste({ clipboard.await() }, { false })
        yield()
        writer.reset(true)
        clipboard.complete("old")
        repeat(10) { yield() }
        assertEquals(0, sent.size)
        writer.paste({ yield(); yield(); "first" }, { false })
        writer.paste({ "second" }, { false })
        repeat(20) { yield() }
        assertEquals(listOf("second"), sent.map { it.data })
    }
}
