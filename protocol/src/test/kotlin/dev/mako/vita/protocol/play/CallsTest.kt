package dev.mako.vita.protocol.play

import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.PendingRequest
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.WireJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val Now = 1_000_000_000_000L
private const val DayMs = 24 * 60 * 60_000L

class CallsTest {
    private fun thread(id: String, change: ThreadShell.() -> ThreadShell = { this }) =
        ThreadShell(id, "p", id, ModelSelection("codex", "m"), latestRunId = "$id-r", createdAt = Now - 1000).change()

    private fun shell(vararg threads: ThreadShell, helpers: List<ThreadShell> = emptyList()) = Shell(threads = threads.associateBy { it.id }, helpers = helpers.associateBy { it.id }, live = true)
    private fun call(method: String, payload: String, shell: Shell = shell(thread("t")), others: Int = 3) = calledFor(method, WireJson.parseToJsonElement(payload), shell, Now) { others }
    private fun command(payload: String, shell: Shell = shell(thread("t")), others: Int = 3) = call("orchestration.dispatchCommand", payload, shell, others)

    @Test
    fun `an answer is known by its request, and by how it was given`() {
        val waits = shell(thread("t") { copy(pendingRuntimeRequest = PendingRequest("q", "user_input", Now - 60_000)) })
        assertEquals(Called(Deed.Answer, "q", setOf(How.Question, How.Soon)), command("""{"type":"runtime-request.respond","threadId":"t","requestId":"q","answers":{}}""", waits))
        assertEquals(Called(Deed.Answer, "q", setOf(How.No, How.Words)), command("""{"type":"runtime-request.respond","threadId":"t","requestId":"q","decision":"decline","feedback":"Not there"}"""))
        assertEquals(Called(Deed.Answer, "q"), command("""{"type":"runtime-request.respond","threadId":"child","requestId":"q","decision":"accept"}"""))
    }

    @Test
    fun `settling knows what lay long and what was the last`() {
        assertEquals(Called(Deed.Settle, "t/t-r"), command("""{"type":"thread.settle","threadId":"t"}"""))
        val old = shell(thread("t") { copy(updatedAt = Now - 8 * DayMs) })
        assertEquals(Called(Deed.Settle, "t/t-r", setOf(How.Old, How.Last)), command("""{"type":"thread.settle","threadId":"t"}""", old, others = 0))
        assertNull(command("""{"type":"thread.settle","threadId":"t"}""", shell(thread("t") { copy(settledOverride = "settled") })))
    }

    @Test
    fun `what the app does for itself is no deed`() {
        val helpers = shell(helpers = listOf(thread("h")))
        for (type in listOf("thread.settle", "thread.snooze", "runtime-request.respond")) assertNull(command("""{"type":"$type","threadId":"h","requestId":"q"}""", helpers))
        assertNull(command("""{"type":"message.dispatch","threadId":"t","text":"Hello"}"""))
        assertNull(command("""{"type":"thread.visit","threadId":"t"}"""))
    }

    @Test
    fun `a pull request is the same one whichever computer it is reached through`() {
        val merge = """{"projectId":"%s","repository":"Sam/Shop","number":218,"action":"merge"}"""
        assertEquals(call("pullRequests.runAction", merge.format("a")), call("pullRequests.runAction", merge.format("b")))
        assertEquals(Called(Deed.Merge, "sam/shop#218"), call("pullRequests.runAction", merge.format("a")))
        assertNull(call("pullRequests.runAction", """{"repository":"s/s","number":1,"action":"close"}"""))
        assertEquals(Called(Deed.Review, "s/s#1@abc", setOf(How.Approves)), call("pullRequests.submitReview", """{"repository":"s/s","number":1,"verdict":"approve","expectedHeadSha":"abc"}"""))
    }

    @Test
    fun `only a turn that ended well and was not looked at can be read`() {
        val done = thread("t") { copy(status = "completed", latestRunCompletedAt = Now) }
        assertEquals("t-r", done.unreadTurn())
        assertEquals("t-r", done.copy(lastVisitedAt = Now - 1).unreadTurn())
        for (not in listOf(done.copy(lastVisitedAt = Now), done.copy(status = "failed"), done.copy(activeRunId = "x"), done.copy(latestRunQuiet = true), done.copy(lineage = done.lineage.copy(sideChat = true)), done.copy(latestRunCompletedAt = null)))
            assertNull(not.unreadTurn())
    }
}
