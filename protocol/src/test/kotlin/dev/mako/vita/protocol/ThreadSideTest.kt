package dev.mako.vita.protocol

import dev.mako.vita.protocol.ThreadActivity.Status
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Setup, background work and spoken status: what stands around a conversation. */
class ThreadSideTest {
    private fun setup(phase: String, vararg stages: Pair<String, String>, ended: Long? = null, sequence: Long = 1, attempt: String? = "a") =
        SetupSnapshot("t", phase, 0, ended, stages = stages.map { SetupSnapshot.Stage(it.first, it.second) }, sequence = sequence, attemptId = attempt)

    private val started = Run("r", 1, "running", requestedAt = 0, startedAt = 5)

    @Test
    fun `a setup keeps its newest snapshot within one attempt`() {
        val held = HeldSetup(setup("running", sequence = 7))
        assertEquals(7, held.take(setup("running", sequence = 3))!!.snapshot.sequence)
        assertEquals(1, held.take(setup("running", sequence = 1, attempt = "b"))!!.snapshot.sequence)
        assertNull(held.take(null))
        assertEquals("done", HeldSetup(setup("done")).take(null)!!.snapshot.phase)
    }

    @Test
    fun `a setup steps back once the agent works`() {
        assertEquals(SetupMode.Card, setupView(setup("running", "fetch" to "running"), emptyList(), mapOf("m" to 1))!!.mode)
        assertEquals(SetupMode.Chip, setupView(setup("running", "setup-script" to "running", "agent" to "done"), listOf(started), mapOf("m" to 1))!!.mode)
        assertNull(setupView(setup("done", "setup-script" to "done", "agent" to "done", ended = 9), listOf(started), mapOf("m" to 1)))
        val failed = setup("done", "setup-script" to "failed", "agent" to "done", ended = 9)
        assertEquals(SetupMode.Summary, setupView(failed, listOf(started), mapOf("m" to 1))!!.mode)
        assertNull("a later message moves on from it", setupView(failed, listOf(started), mapOf("m" to 1, "n" to 20)))
    }

    @Test
    fun `background work is named by what it waits for`() {
        val dev = BackgroundTask("1", "command", description = "npm run dev")
        val agent = BackgroundTask("2", "subagent")
        assertEquals("Running · npm run dev", backgroundWorkTitle(listOf(dev)))
        assertEquals("Waiting on a subagent", backgroundWorkTitle(listOf(agent)))
        assertEquals("Waiting on 1 subagent and 1 command", backgroundWorkTitle(listOf(dev, agent)))
        assertEquals("Waiting on you · Sign in", backgroundWorkTitle(listOf(dev, BackgroundTask("3", description = "Sign in", needsUserAction = true))))
        assertNull(backgroundWorkTitle(emptyList()))
    }

    @Test
    fun `finds the watched pull request whatever its spelling`() {
        val link = PullRequestLink(repository = "Mako/Shop", number = 4, url = "u", host = "GitHub.com", snapshot = PullRequestSnapshot("open", "Fix", baseBranch = "main", mergeability = "conflicting", checksState = "failing"))
        val watch = pullWatches(listOf(BackgroundTask("pull-request-watch:github.com/mako/shop#4", "monitor")), listOf(link)).single()
        assertEquals(link, watch.link)
        assertEquals(listOf("Open", "Conflicts with main", "Checks failing"), pullFacts(link.snapshot!!).map { it.text })
    }

    private fun StatusAnnouncer.says(status: Status, run: String? = null, runStatus: String? = null, request: String? = null) = next(ThreadActivity(status, request, run, runStatus))

    @Test
    fun `says how a turn goes and never what was before`() {
        val voice = StatusAnnouncer()
        assertNull(voice.says(Status.Idle, "r1", "completed"))
        assertEquals("Working", voice.says(Status.Working, "r2", "running"))
        assertEquals("Needs approval", voice.says(Status.Approval, "r2", "running", "q1"))
        assertNull(voice.says(Status.Approval, "r2", "running", "q1"))
        assertEquals("Needs approval", voice.says(Status.Approval, "r2", "running", "q2"))
        assertNull(voice.says(Status.Working, "r2", "running"))
        assertNull(voice.says(Status.Idle, "r2", "running"))
        assertEquals("Done", voice.says(Status.Idle, "r2", "completed"))
        assertNull(voice.says(Status.Idle, "r2", "completed"))
    }

    @Test
    fun `an old run that settles late is not the end of this turn`() {
        val voice = StatusAnnouncer()
        assertNull(voice.says(Status.Idle, "r1", "running"))
        assertEquals("Working", voice.says(Status.Working, "r1", "running"))
        assertNull(voice.says(Status.Idle, "r1", "completed"))
    }

    @Test
    fun `an answered card is not announced again when the list catches up`() {
        val voice = StatusAnnouncer()
        fun input(approval: String?, listed: String?) = ActivityInput(null, approval, listed, listed != null, working = true, "r", "running")
        voice.next(input(null, null))
        assertEquals("Needs your input", voice.next(input("q", null)))
        assertNull(voice.next(input(null, "q")))
    }

    @Test
    fun `lists side chats oldest first and says which one asks`() {
        fun chat(id: String, at: Long, request: PendingRequest? = null, archived: Long? = null) = id to ThreadShell(
            id, "p", id, ModelSelection("codex", "m"), lineage = Lineage("t", "fork", sideChat = true), createdAt = at, pendingRuntimeRequest = request, archivedAt = archived,
        )
        val chats = sideChats(mapOf(chat("b", 2, PendingRequest("q", "command", 1)), chat("a", 1), chat("c", 3, archived = 4)), "t")
        assertEquals(listOf("a" to null, "b" to "needs approval"), chats.map { it.id to it.need })
    }

    @Test
    fun `background work finds the command that started it`() {
        fun command(id: String, native: String) = TurnItem(id = id, type = "command_execution", threadId = "t", ordinal = 1, status = "completed", updatedAt = 1, nativeItemRef = buildJsonObject { put("nativeId", native) })
        val items = listOf(command("a", "agent-terminal:run-dev-server"), command("b", "agent-terminal:other"), command("c", "tool-3"))
        val tasks = listOf(BackgroundTask("run-dev-server", "command"), BackgroundTask("x", "command", nativeItemId = "tool-3"), BackgroundTask("server", "command"))
        assertEquals(listOf("a", "c", null), backgroundEntries(tasks, items).map { it.item?.id })
    }
}
