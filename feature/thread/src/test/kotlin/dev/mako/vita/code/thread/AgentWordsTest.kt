package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.ui.thread.Folder
import dev.mako.vita.code.ui.thread.destinationsOf
import dev.mako.vita.code.ui.thread.foldersOn
import dev.mako.vita.code.ui.thread.guestProblem
import dev.mako.vita.code.ui.thread.guestShareOf
import dev.mako.vita.protocol.Lineage
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ProgressLine
import dev.mako.vita.protocol.RemoteChild
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Run
import dev.mako.vita.protocol.Subagent
import dev.mako.vita.protocol.SubagentWorkflow
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.agentTree
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AgentWordsTest {
    @Before fun language() = Language.start(RuntimeEnvironment.getApplication(), Prefs(File(RuntimeEnvironment.getApplication().filesDir, "prefs.json"), CoroutineScope(Dispatchers.Unconfined)))

    private fun json(text: String): JsonObject = WireJson.parseToJsonElement(text).jsonObject
    private val item = TurnItem("i", "subagent", "t", ordinal = 1, status = "running", updatedAt = 1, title = "Find flaky tests", subagentId = "a", childThreadId = "c")

    @Test
    fun `a running agent is one sentence and the live record wins`() {
        assertEquals("Find flaky tests is working", agentSentence("m", item, null).says)
        val live = Subagent("a", "running", progress = "Reading\n**setup.ts**", childThreadId = "c")
        assertEquals("Find flaky tests · Reading setup.ts", agentSentence("m", item, live).says)
        val recorded = item.copy(driver = "codex")
        assertEquals("codex", agentSentence("m", recorded, live).driver)
        assertEquals("claudeAgent", agentSentence("m", recorded, live.copy(driver = "claudeAgent")).driver)
        val done = agentSentence("m", item, live.copy(status = "failed", result = "Out of tokens"))
        assertEquals("Find flaky tests failed: Out of tokens", done.says)
        assertEquals(ThreadStatus.Failed, done.pulse)
        val stopped = agentSentence("m", item, live.copy(status = "interrupted"))
        assertEquals(ThreadStatus.Offline, stopped.pulse)
        val parked = agentSentence("m", item.copy(completedAt = 42), live.copy(status = "idle", parked = true))
        assertEquals(ThreadStatus.Waiting, parked.pulse)
        assertEquals("Find flaky tests is waiting", parked.says)
        assertFalse(parked.running)
        assertNull(parked.completedAt)
        assertFalse(stopped.running)
        assertFalse(done.running)
        val finished = agentSentence("m", item.copy(progress = "Still testing"), live.copy(status = "completed", progress = null, completedAt = 40))
        assertFalse(finished.running)
        assertEquals(40L, finished.completedAt)
        assertEquals(null, finished.preview)
        val far = agentSentence("m", item.copy(childThreadId = null, status = "completed", remoteChild = RemoteChild("n", "x", "Studio")), null)
        assertEquals("Find flaky tests finished on Studio", far.says)
        assertEquals(AgentPlace("n", "x", "Studio"), far.place)
    }

    @Test
    fun `now says what an agent does and not that it works`() {
        fun card(status: ThreadStatus, word: String, detail: String? = null) = AgentCard("k", 0, "Rounding of totals", status, word, "", detail, 1, null, status == ThreadStatus.Working, null)
        assertEquals("Runs the tests", agentDoes(card(ThreadStatus.Working, "Working", "Runs the tests")) { error("already has a detail") })
        assertNull(agentDoes(card(ThreadStatus.Working, "Working")) { null })
        assertEquals("what the phone has written about its thread", "Compares receipts", agentDoes(card(ThreadStatus.Working, "Working")) { ProgressLine("Compares two receipts line by line", "Compares receipts") })
        assertEquals("Completed", agentDoes(card(ThreadStatus.Ready, "Completed")) { error("must not follow a finished agent") })
        assertEquals("Waiting", agentDoes(card(ThreadStatus.Waiting, "Waiting")) { ProgressLine("Still adding up") })
    }

    @Test
    fun `a workflow counts its phases and opens only members with a thread`() {
        val flow = SubagentWorkflow(
            name = "Release", phases = listOf(SubagentWorkflow.Phase(0, "Plan"), SubagentWorkflow.Phase(1, "Build")),
            agents = listOf(
                SubagentWorkflow.Agent(0, "Planner", state = "completed", phaseIndex = 0, cached = true),
                SubagentWorkflow.Agent(1, "Builder", state = "running", phaseIndex = 1, childThreadId = "b"),
                SubagentWorkflow.Agent(2, "Tester", state = "queued", phaseIndex = 1, childThreadId = "missing"),
            ),
        )
        val agent = Subagent("w", "running", title = "Ship it", threadId = "t", runId = "r", workflow = flow, startedAt = 1)
        val shell = ThreadShell("b", "p", "Builder", ModelSelection("claude", "opus"), lineage = Lineage("t", "subagent"), createdAt = 1)
        val runs = listOf(Run("r", 1, "running", requestedAt = 1, startedAt = 1))
        val tree = agentTree("t", runs, listOf(agent), listOf(shell), true)
        assertEquals("Builder and Tester, counted separately", 2, tree.running)
        val core = ThreadCore(true, runs, listOf(agent), emptyMap())
        val card = AgentWriter("m", emptyMap()) { null }.cards(AgentsNow(true, tree, mapOf("b" to shell), core, emptySet()), null).single()
        assertEquals("Release", card.title)
        assertEquals("1 of 3 agents done", card.facts)
        val phases = checkNotNull(card.phases)
        assertEquals(listOf(null, "0/2"), phases.map { it.count })
        assertEquals("Completed, from before", phases[0].members.single().word)
        assertEquals(listOf("m:b", null), phases[1].members.map { it.place?.key })
        assertNull("only Claude's own workflows can be stopped", card.stop)
    }

    @Test
    fun `reads who a thread is shared with`() {
        val share = guestShareOf(json("""{"guestShare":{"id":"g","expiresAt":"2026-12-23T00:00:00.000Z","guestName":null,"messages":[{"id":"1","status":"pending"},{"id":"2","status":"sent"}]}}"""))!!
        assertEquals(1, share.pending)
        assertNull(share.guest)
        assertNull(guestShareOf(json("""{"guestShare":null}""")))
        val off = RpcException("guestShare.create", "GuestShareCreateError", "guestShare.create failed", json("""{"reason":"disabled"}"""))
        assertEquals("Guest links are off on Demo. Turn them on in its settings.", guestProblem(off, "Demo"))
    }

    @Test
    fun `only an agent's own tool can be turned off`() {
        val settings = json("""{"mcpServers":{"linear":{}},"projectSettingsOverrides":{"p":{"mcpServers":{"figma":{"transport":"http"},"named":{}}}},"disabledAgentMcpServers":["linear","notion"]}""")
        assertTrue(isMachineServer(settings, "linear"))
        assertTrue(isMachineServer(settings, "figma"))
        assertFalse(isMachineServer(settings, "named"))
        assertFalse(isServerOff(settings, "linear"))
        assertTrue(isServerOff(settings, "notion"))
    }

    @Test
    fun `a machine that only lacks a project can still be chosen`() {
        val options = destinationsOf(json("""{"options":[{"environmentId":"a","label":"Studio","projectId":null,"reason":"Choose a project","projectSelectionRequired":true,"projectChoices":[{"id":"p","title":"Shop","workspaceRoot":"/shop"}]},{"environmentId":"b","label":"Old","projectId":null,"reason":"Offline"}]}"""))
        assertEquals(listOf(true, false), options.map { it.possible })
        assertEquals(listOf(Folder("p", "Shop", "/shop")) to null, foldersOn(options[0], null, null))
    }
}
