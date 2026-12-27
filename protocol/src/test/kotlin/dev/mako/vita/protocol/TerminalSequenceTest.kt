package dev.mako.vita.protocol

import dev.mako.vita.protocol.TerminalSequence.Rest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalSequenceTest {
    private val e = "\u001b"
    private val cut = TerminalSequence.after(0, "$e[3")

    @Test
    fun `keeps line breaks the terminal ran inside a cut sequence`() {
        assertEquals(Rest(0, "\r\nREADY"), TerminalSequence.skipContinuation(cut, "\r\n1mREADY"))
        assertEquals(Rest(0, "\r\n$e[mREADY"), TerminalSequence.skipContinuation(cut, "\r\n1$e[mREADY"))
        assertEquals(Rest(0, "\r\nREADY"), TerminalSequence.retain("$e[3\r\n1mREADY", 9))
        assertEquals(Rest(cut, "\r\n"), TerminalSequence.retain("$e[3\r\n1234567", 9))
        assertEquals(Rest(0, "\r\n$e[31"), TerminalSequence.retain("$e[3\r\n$e[31", 6))
        assertEquals(Rest(0, "\r\n$e[3\r\n1"), TerminalSequence.retain("$e[3\r\n$e[3\r\n1", 8))
    }

    @Test
    fun `keeps a new sequence after a cut one and still eats the terminator`() {
        assertEquals("$e[?2004hREADY", TerminalSequence.retained("$e]0;title$e[?2004hREADY", 15))
        assertEquals("\r\n$e[mREADY", TerminalSequence.retained("$e[3\r\n1$e[mREADY", 11))
        assertEquals("\r\n$e", TerminalSequence.retained("$e[3\r\n1$e", 4))
        assertEquals("READY", TerminalSequence.retained("$e]0;title$e\\READY", 10))
    }

    @Test
    fun `holds a last escape until it is clear what it starts`() {
        val title = TerminalSequence.after(0, "$e]0;ti")
        val held = TerminalSequence.skipContinuation(title, "tle$e")
        assertEquals("", held.data)
        assertEquals("X", TerminalSequence.skipContinuation(held.state, "\\X").data)
        assertEquals("$e[1mX", TerminalSequence.skipContinuation(held.state, "[1mX").data)
    }

    @Test
    fun `never starts inside a character`() {
        val text = "a".repeat(10) + "€".repeat(10)
        val kept = TerminalSequence.retained(text, 10)
        assertEquals("€€€", kept)
    }

    @Test
    fun `splits long input without breaking a pair`() {
        val text = "y".repeat(TerminalWriteMax - 1) + "\ud83d\ude00" + "z"
        val chunks = chunkTerminalWrite(text)
        assertEquals(text, chunks.joinToString(""))
        assertTrue(chunks.all { it.length <= TerminalWriteMax && !it.last().isHighSurrogate() })
        assertEquals(listOf("start", "continue", "end"), List(3) { terminalWritePhase(it, 3) })
        assertEquals(null, terminalWritePhase(0, 1))
    }
}
