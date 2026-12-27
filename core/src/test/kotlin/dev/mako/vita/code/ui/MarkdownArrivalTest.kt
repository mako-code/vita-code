package dev.mako.vita.code.ui

import org.junit.Assert.*
import org.junit.Test

class MarkdownArrivalTest {
    @Test fun `a complete reply appears progressively even when its first packet is large`() {
        for (text in listOf("These words arrived all together.", "これはテストです。", "🌱 ".repeat(110), "file ".repeat(10000))) {
            val starts = mutableListOf<Int>()
            val chunks = mutableListOf<String>()
            forEachReveal("old " + text, 4) { start, end ->
                starts += start
                chunks += ("old " + text).substring(start, end)
            }
            assertEquals(4, starts.first())
            assertEquals(text, chunks.joinToString(""))
            assertTrue(chunks.size in 2..13)
            assertFalse(chunks.any { it.last().isHighSurrogate() || it.first().isLowSurrogate() })
        }
    }
}
