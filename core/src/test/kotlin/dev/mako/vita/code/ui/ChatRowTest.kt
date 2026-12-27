package dev.mako.vita.code.ui

import dev.mako.vita.code.ui.chats.chatRow
import org.junit.Assert.assertEquals
import org.junit.Test

/** The order in which chats stand beside each other. */
class ChatRowTest {
    @Test
    fun `the next one is whoever waited first, and nobody changes place while one goes through them`() {
        val live = listOf("asks", "works", "works too")
        val row = chatRow(emptyList(), "quiet", live)
        assertEquals(listOf("quiet", "asks", "works", "works too"), row)
        assertEquals("one of them begins it as well", listOf("works", "asks", "works too"), chatRow(emptyList(), "works", live))
        assertEquals("one that has been answered stays", row, chatRow(row, "asks", listOf("works", "works too")))
        assertEquals("a new one joins at the end", row + "new", chatRow(row, "works", listOf("new") + live))
        assertEquals("alone", listOf("quiet"), chatRow(emptyList(), "quiet", emptyList()))
    }
}
