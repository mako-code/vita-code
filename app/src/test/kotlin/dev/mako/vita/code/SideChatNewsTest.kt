package dev.mako.vita.code

import dev.mako.vita.code.connect.Alert
import dev.mako.vita.code.connect.AlertChange
import dev.mako.vita.code.connect.AlertRules
import dev.mako.vita.code.connect.Phase
import dev.mako.vita.code.watch.withSideChatNews
import dev.mako.vita.protocol.BackgroundTask
import dev.mako.vita.protocol.Lineage
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.PendingRequest
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ThreadShell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SideChatNewsTest {
    private val now = 1_800_000_000_000L
    private val rules = AlertRules()
    private val parent = ThreadShell("parent", "p", "Main work", ModelSelection("codex", "m"), createdAt = now)
    private val chat = parent.copy(id = "chat", title = "Side question", lineage = Lineage(parentThreadId = "parent", relationshipToParent = "fork", rootThreadId = "parent", sideChat = true))
    private val working = chat.copy(status = "running", activityRunStatus = "running", latestRunId = "r1", activeRunId = "r1")
    private val done = chat.copy(status = "completed", latestRunId = "r1", latestRunCompletedAt = now)

    private fun say(vararg threads: ThreadShell): List<Alert> =
        rules.update("mac", Shell(1, threads = threads.associateBy { it.id }, live = true).withSideChatNews(), now, onlyWhenNeeded = false).filterIsInstance<AlertChange.Post>().map { it.alert }

    @Test
    fun `a side chat that ends tells once, by its own name`() {
        assertEquals(emptyList<Alert>(), say(parent, working))
        assertEquals(listOf(Triple("chat", "Side question", Phase.Completed)), say(parent, done).map { Triple(it.threadId, it.title, it.phase) })
        assertEquals(emptyList<Alert>(), say(parent, done))
    }

    @Test
    fun `what it asks is asked by the thread it hangs on, and its end is still told`() {
        say(parent, working)
        val asks = say(parent, working.copy(pendingRuntimeRequest = PendingRequest("q", "command", now))).single()
        assertEquals(listOf("parent", "chat", "q"), listOf(asks.threadId, asks.requestThreadId, asks.requestId))
        assertEquals(Phase.Approval, asks.phase)
        assertEquals(emptyList<Alert>(), say(parent, working))
        assertEquals("chat", say(parent, done).single().threadId)
    }

    @Test
    fun `an archived one is quiet, and a list without any stays as it is`() {
        say(parent, working)
        assertEquals(emptyList<Alert>(), say(parent, done.copy(archivedAt = now)))
        val plain = Shell(1, threads = mapOf("parent" to parent))
        assertSame(plain, plain.withSideChatNews())
    }

    @Test
    fun `a side chat that waits for a sign-in is told on the thread it hangs on`() {
        say(parent, working)
        val waits = working.copy(pendingBackgroundTasks = listOf(BackgroundTask(taskId = "t", needsUserAction = true, needsUserActionAt = now)))
        val asks = say(parent, waits).single()
        assertEquals(listOf("parent", "chat", "task/t"), listOf(asks.threadId, asks.requestThreadId, asks.asks))
        assertEquals(emptyList<Alert>(), say(parent, waits))
    }
}
