package dev.mako.vita.code.ui

import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.chats.LiveChat
import dev.mako.vita.code.ui.chats.switchGroups
import dev.mako.vita.protocol.ThreadStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatChoicesTest {
    private fun chat(machine: String, status: ThreadStatus) = LiveChat(
        machine, "t", "Review", null, status, null,
        R.string.core_chat_asks_question.takeIf { status == ThreadStatus.Input }, null,
    )

    @Test
    fun `same titled chats on other machines stay available and waiting requests come first`() {
        val here = chat("a", ThreadStatus.Input)
        val work = chat("b", ThreadStatus.Working)
        val ask = chat("c", ThreadStatus.Input)
        val pin = chat("d", ThreadStatus.Done)
        val offline = chat("e", ThreadStatus.Offline)
        val groups = switchGroups(listOf(pin, here, work, ask, offline), here.key)
        assertEquals(listOf(R.string.core_thread_run_needs_you, R.string.core_chat_working, R.string.core_menu_pinned), groups.map { it.first })
        assertEquals(listOf(ask, work, pin, offline), groups.flatMap { it.second })
        assertTrue(switchGroups(listOf(here), here.key).isEmpty())
    }
}
