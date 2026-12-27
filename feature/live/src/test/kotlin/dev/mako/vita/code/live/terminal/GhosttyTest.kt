package dev.mako.vita.code.live.terminal

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Runs the real emulator when VITA_TERMINAL_LIB names a build of it for this computer. */
class GhosttyTest {
    private var handle = 0L
    private lateinit var reader: TerminalFrameReader
    private val esc = "\u001b"

    @Before
    fun open() {
        val library = System.getenv("VITA_TERMINAL_LIB")
        assumeTrue(library != null)
        System.setProperty("vita.terminal.library", library)
        handle = Ghostty.create(20, 5)
        assertTrue(handle != 0L)
        Ghostty.theme(handle, 0xFFEEEEEE.toInt(), 0xFF101010.toInt(), 0xFFFFFFFF.toInt(), IntArray(16) { 0xFF000000.toInt() or it }, true)
        Ghostty.resize(handle, 20, 5, 10, 20)
        reader = TerminalFrameReader(handle)
    }

    @After
    fun close() {
        if (handle != 0L) Ghostty.destroy(handle)
    }

    private fun feed(text: String) = text.toByteArray().let { Ghostty.feed(handle, it, 0, it.size) }?.decodeToString()
    private fun frame() = reader.read(0, 0)!!

    @Test
    fun `draws text, colors and wide letters`() {
        feed("plain $esc[1;31mred$esc[0m\r\n$esc[7mx$esc[0m 漢 e\u0301 👩‍💻\r\n$esc[4:3;58;2;1;2;3mu")
        val frame = frame()
        assertEquals(20, frame.cols)
        assertEquals(5, frame.rows)
        assertEquals("plain red", frame.row(0)!!.text)
        assertEquals(0xFF000001.toInt(), frame.row(0)!!.foreground(6))
        assertTrue(frame.row(0)!!.flags(6) and TerminalRow.Bold != 0)
        val second = frame.row(1)!!
        assertEquals(0xFF101010.toInt(), second.foreground(0))
        assertEquals(0xFFEEEEEE.toInt(), second.background(0))
        assertEquals('漢'.code, second.char(2))
        assertTrue(second.flags(2) and TerminalRow.Wide != 0)
        assertTrue(second.flags(3) and TerminalRow.Skip != 0)
        assertEquals("e\u0301", second.cluster(5))
        assertEquals(3, frame.row(2)!!.underline(0))
        assertEquals(0xFF010203.toInt(), frame.row(2)!!.underlineColor(0))
        assertEquals(1, frame.cursorX)
        assertEquals(2, frame.cursorY)
        assertTrue(frame.cursorVisible)
        assertEquals(3, frame.usedRows)
    }

    @Test
    fun `keeps rows that only moved`() {
        feed((1..5).joinToString("\r\n") { "line $it" })
        val before = frame()
        feed("\r\nline 6")
        val after = frame()
        assertSame(before.row(1), after.row(0))
        assertEquals("line 6", after.row(4)!!.text)
        assertEquals("line 1", after.row(-1)!!.text)
        assertEquals(1, after.rowsAbove)
    }

    @Test
    fun `scrolls back, stays there and returns`() {
        feed((1..40).joinToString("\r\n") { "line $it" })
        assertEquals(35, frame().rowsAbove)
        assertEquals(-3, Ghostty.scroll(handle, -3))
        val back = frame()
        assertEquals("line 33", back.row(0)!!.text)
        assertEquals("line 38", back.row(5)!!.text)
        assertFalse(back.atEnd)
        feed("\r\nline 41")
        assertEquals("line 33", frame().row(0)!!.text)
        assertEquals(4, frame().rowsBelow)
        assertEquals(-32, Ghostty.scroll(handle, -100))
        assertEquals(0, frame().rowsAbove)
        Ghostty.scrollToEnd(handle)
        assertTrue(frame().atEnd)
        assertEquals("line 41", frame().row(4)!!.text)
    }

    @Test
    fun `answers questions and knows the modes`() {
        assertEquals("$esc[1;1R", feed("$esc[6n"))
        assertTrue(feed("$esc[c")!!.startsWith("$esc[?"))
        assertFalse(Ghostty.wantsPasteMarkers(handle))
        feed("$esc[?2004h$esc[?1049h$esc[?1000h$esc[?1006h")
        assertTrue(Ghostty.wantsPasteMarkers(handle))
        val frame = frame()
        assertTrue(frame.alternate && frame.followsMouse && frame.scrollsWithArrows)
        assertEquals("$esc[<64;3;2M", Ghostty.mouse(handle, Ghostty.WheelUp, false, 25, 30)?.decodeToString())
        assertEquals("$esc[<0;1;1M", Ghostty.mouse(handle, Ghostty.MouseLeft, false, 5, 5)?.decodeToString())
        assertEquals("$esc[<0;1;1m", Ghostty.mouse(handle, Ghostty.MouseLeft, true, 5, 5)?.decodeToString())
        feed("$esc[?2026h")
        assertTrue(Ghostty.held(handle))
        feed("$esc[?2026l")
        assertFalse(Ghostty.held(handle))
    }

    @Test
    fun `selects words and joins wrapped lines`() {
        feed("one two three four five six   \r\nnext")
        assertTrue(Ghostty.selectWord(handle, 5, 0))
        assertEquals("two", Ghostty.selectedText(handle)?.decodeToString())
        assertEquals(TerminalFrame.Selection(4, 0, 6, 0), frame().selection)
        // A drag never lets go of the word, in either direction.
        assertTrue(Ghostty.extendTo(handle, 1, 0))
        assertEquals("ne two", Ghostty.selectedText(handle)?.decodeToString())
        assertTrue(Ghostty.extendTo(handle, 5, 1))
        assertEquals("two three four five si", Ghostty.selectedText(handle)?.decodeToString())
        assertTrue(Ghostty.holdHandle(handle, true))
        assertTrue(Ghostty.extendTo(handle, 0, 1))
        assertEquals(1, frame().selection!!.startY)
        assertTrue(Ghostty.selectAll(handle))
        assertEquals("one two three four five six\nnext", Ghostty.selectedText(handle)?.decodeToString())
        Ghostty.clearSelection(handle)
        assertNull(frame().selection)
        assertNull(Ghostty.selectedText(handle))
        assertFalse(Ghostty.selectWord(handle, 15, 3))
    }

    @Test
    fun `a selection follows its text and goes when the text does`() {
        feed("one two\r\n")
        assertTrue(Ghostty.selectWord(handle, 5, 0))
        feed("a\r\nb\r\nc\r\nd\r\ne\r\nf\r\n")
        assertEquals("two", Ghostty.selectedText(handle)?.decodeToString())
        Ghostty.reset(handle)
        assertNull(frame().selection)
        assertNull(Ghostty.selectedText(handle))
    }

    @Test
    fun `finds addresses`() {
        feed("go http://a.b/cdef/ghi). $esc]8;;https://hidden.example\u0007here$esc]8;;\u0007")
        val frame = frame()
        assertEquals("http://a.b/cdef/ghi", frame.linkAt(10, 0)?.url)
        assertEquals("http://a.b/cdef/ghi", frame.linkAt(0, 1)?.url)
        assertNull(frame.linkAt(0, 0))
        assertNull(frame.linkAt(2, 1))
        assertEquals("https://hidden.example", Ghostty.linkAt(handle, 6, 1)?.decodeToString())
        assertNull(Ghostty.linkAt(handle, 0, 0))
    }

    @Test
    fun `survives odd input and sizes`() {
        assertNotNull(frame())
        val junk = ByteArray(200_000) { (it * 31 + it / 7).toByte() }
        for (from in junk.indices step 8192) Ghostty.feed(handle, junk, from, minOf(8192, junk.size - from))
        for ((cols, rows) in listOf(2 to 2, 400 to 200, 80 to 24)) {
            Ghostty.resize(handle, cols, rows, 9, 18)
            assertEquals(cols, frame().cols)
        }
        Ghostty.reset(handle)
        assertEquals("", frame().visibleText())
        assertArrayEquals(null, Ghostty.feed(handle, "a".toByteArray(), 0, 1))
    }

    @Test
    fun `measures heavy output`() {
        Ghostty.resize(handle, 60, 50, 16, 34)
        val line = "$esc[32m+ added $esc[0mline with some $esc[1mbold$esc[0m words and a number 1234567\r\n".toByteArray()
        val chunk = ByteArray(line.size * 200) { line[it % line.size] }
        repeat(50) { Ghostty.feed(handle, chunk, 0, chunk.size); frame() }
        val started = System.nanoTime()
        repeat(200) { Ghostty.feed(handle, chunk, 0, chunk.size); frame() }
        val each = (System.nanoTime() - started) / 200 / 1000
        println("feed ${chunk.size} bytes and take a frame: $each us")
        assertTrue(each < 8_000)
    }
}
