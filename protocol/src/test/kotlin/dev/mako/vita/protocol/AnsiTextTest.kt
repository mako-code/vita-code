package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class AnsiTextTest {
    private fun read(vararg chunks: String) = AnsiText().apply { chunks.forEach(::append) }
    private fun AnsiText.text() = lines().joinToString("\n") { it.text }

    @Test
    fun `colors span what follows them, also across chunks`() {
        val line = read("a \u001b[1;3", "1mred\u001b[0m b").lines().single()
        assertEquals("a red b", line.text)
        assertEquals(listOf(AnsiSpan(2, 5, AnsiStyle(color = 1, bold = true))), line.spans)
        assertEquals(0x1ff8000, read("\u001b[38;2;255;128;0mx").lines().single().spans.single().style.color)
        assertEquals(208, read("\u001b[38;5;208mx").lines().single().spans.single().style.color)
    }

    @Test
    fun `progress rewrites its line`() {
        assertEquals("100%\ndone", read("10%\r 50%\r100%\ndone").text())
        assertEquals("ok", read("loading\r\u001b[Kok").text())
        assertEquals("one\nTWO\nthree", read("one\ntwo\nthree\u001b[1A\rTWO\u001b[1B").text())
    }

    @Test
    fun `titles and unknown sequences leave no trace`() {
        assertEquals("hi there", read("\u001b]0;title\u0007hi\u001b[?25l there\u001b[?25h").text())
        assertEquals("hi", read("\u001b]8;;http://a\u001b\\hi\u001b]8;;\u001b\\").text())
    }

    @Test
    fun `keeps the newest lines and reuses the rest`() {
        val text = AnsiText(maxLines = 3)
        text.append("1\n2\n3\n4")
        assertEquals("2\n3\n4", text.text())
        assertEquals(1, text.dropped)
        val before = text.lines()
        text.append("!")
        assertSame(before[1], text.lines()[1])
    }
}
