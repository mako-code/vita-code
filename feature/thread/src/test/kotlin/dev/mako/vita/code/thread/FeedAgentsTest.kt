package dev.mako.vita.code.thread

import dev.mako.vita.protocol.FeedChild
import dev.mako.vita.protocol.Lineage
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.PendingRequest
import dev.mako.vita.protocol.ThreadShell
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedAgentsTest {
    private val chat = ThreadShell("t", "p", "Chat", ModelSelection("codex", "model"), createdAt = 1)
    private val child = chat.copy(id = "c", lineage = Lineage("t", "subagent"))
    private val request = PendingRequest("q", "approval", 2)

    private fun agents(vararg rows: ThreadShell) = feedAgents(rows.associateBy { it.id }, "desk", "t")

    @Test fun `preview and snooze updates leave the feed alone but a provider child changes it`() {
        val original = agents(chat)
        assertEquals(original, agents(chat.copy(title = "Other", updatedAt = 42, snoozedUntil = 5000)))
        val provider = chat.copy(creationSource = "provider", lineage = Lineage("parent", "subagent"))
        assertEquals(FeedAgents(true, emptySet()), agents(provider))
    }

    @Test fun `an approval two levels down still marks the direct child and clears on archive`() {
        val nested = child.copy(id = "nested", lineage = Lineage("c", "subagent"), status = "running", pendingRuntimeRequest = request)
        val waiting = FeedAgents(false, setOf(FeedChild("desk", "c")))
        assertEquals(waiting, agents(chat, child, nested))
        assertEquals(waiting, agents(chat, child.copy(pendingRuntimeRequest = request)))
        assertEquals(agents(chat), agents(chat, child.copy(archivedAt = 3), nested))
        assertEquals(agents(chat), agents(chat, nested))
    }
}
