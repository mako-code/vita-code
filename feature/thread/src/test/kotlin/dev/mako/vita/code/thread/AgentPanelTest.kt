package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Lineage
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.Run
import dev.mako.vita.protocol.Subagent
import dev.mako.vita.protocol.SubagentWorkflow
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.WorkflowPhase
import dev.mako.vita.protocol.agentTree
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun child(id: String, title: String, parent: String, status: String = "completed") =
    ThreadShell(id, "p", title, ModelSelection("claude", "claude-opus-5-6"), lineage = Lineage(parent, "subagent"), status = status, createdAt = 1)

/** Who belongs to whom, how many there are and how each ended. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AgentPanelTest {
    @Before fun language() = Language.start(RuntimeEnvironment.getApplication(), Prefs(File(RuntimeEnvironment.getApplication().filesDir, "prefs.json"), CoroutineScope(Dispatchers.Unconfined)))

    private fun card(key: String, status: ThreadStatus, depth: Int = 0, phases: List<PhaseCard>? = null): AgentCard {
        val works = status == ThreadStatus.Working
        return AgentCard(key, depth, key, status, "", "", null, 1, if (works) null else 2, works, AgentPlace("m", key), phases = phases, completed = status == ThreadStatus.Done)
    }

    private fun phase(members: List<AgentCard>) =
        PhaseCard("0", "Build", null, WorkflowPhase.Tone.Working, members, WorkflowPhase("0", "Build", emptyList(), 0, WorkflowPhase.Tone.Working))

    @Test fun `a family counts everyone below once and leaves the parent out`() {
        val cards = listOf(
            card("root", ThreadStatus.Working), card("lead", ThreadStatus.Done, 1), card("deep", ThreadStatus.Failed, 2),
            card("asks", ThreadStatus.Working, 1), card("other", ThreadStatus.Working),
        )
        val section = BoardSection(BoardPart.Running, cards, 2)
        val families = section.families(setOf("m:asks"))
        assertEquals(setOf("root", "lead"), families.keys)
        assertEquals(FamilyTally(total = 3, asks = 1, failed = 1), families["root"])
        assertEquals(FamilyTally(total = 1, failed = 1), families["lead"])
    }

    @Test fun `a workflow below an agent counts its members and not itself`() {
        val flow = card("flow", ThreadStatus.Working, 1, listOf(phase(listOf(card("one", ThreadStatus.Done, 1), card("two", ThreadStatus.Working, 1)))))
        val families = BoardSection(BoardPart.Running, listOf(card("root", ThreadStatus.Done), flow), 1).families(emptySet())
        assertEquals(FamilyTally(total = 2, running = 1), families["root"])
    }

    @Test fun `failures are counted only where they are listed`() {
        val board = agentBoard(listOf(card("works", ThreadStatus.Working), card("below", ThreadStatus.Failed, 1), card("broke", ThreadStatus.Failed), card("fine", ThreadStatus.Done)), emptySet())
        assertEquals(mapOf(BoardPart.Running to 0, BoardPart.Ended to 1), board.sections.associate { it.part to it.failed })
        assertEquals(2, board.visible(AgentFilter.History, "", emptySet()).single().failed)
        assertEquals(0, board.visible(AgentFilter.Active, "", emptySet()).single().failed)
    }

    @Test fun `a flat list still knows who started whom`() {
        val helper = card("helper", ThreadStatus.Working, 2)
        val flow = card("flow", ThreadStatus.Working, 0, listOf(phase(listOf(card("member", ThreadStatus.Working, 1), helper))))
        val board = agentBoard(listOf(card("lead", ThreadStatus.Done), card("cart", ThreadStatus.Working, 1), flow), emptySet())
        val active = board.visible(AgentFilter.Active, "", emptySet()).single()
        assertEquals(mapOf("cart" to "lead", "member" to "flow", "helper" to "member"), active.origins)
        assertTrue("the tree shows it by its place", board.sections.all { it.origins.isEmpty() })
    }

    @Test fun `details are offered only when the result says more`() {
        val done = card("done", ThreadStatus.Done).copy(detail = "All totals add up", result = "All totals\nadd up")
        assertFalse(done.tellsMore)
        assertTrue(done.copy(detail = "All totals").tellsMore)
        assertFalse("an earlier result is not this one's", done.copy(detail = null, running = true).tellsMore)
    }

    @Test fun `finished, stopped and failed work look different`() {
        fun status(of: String): ThreadStatus {
            val agent = Subagent("a", of, title = "Cart", threadId = "t", runId = "r", childThreadId = "c", startedAt = 1, completedAt = 2)
            return cards(listOf(agent), listOf(child("c", "Cart", "t"))).single().status
        }
        assertEquals(
            listOf(ThreadStatus.Done, ThreadStatus.Offline, ThreadStatus.Offline, ThreadStatus.Failed),
            listOf("completed", "cancelled", "interrupted", "failed").map(::status),
        )
    }

    @Test fun `a failed member keeps its whole error and stands over its helpers`() {
        val error = "Build failed\n\n" + "The linker ran out of memory. ".repeat(30)
        val flow = SubagentWorkflow(
            name = "Release", phases = listOf(SubagentWorkflow.Phase(0, "Build")),
            agents = listOf(SubagentWorkflow.Agent(0, "Builder", state = "failed", phaseIndex = 0, childThreadId = "b", result = error)),
        )
        val agent = Subagent("w", "running", title = "Ship it", threadId = "t", runId = "r", workflow = flow, startedAt = 1)
        val members = cards(listOf(agent), listOf(child("b", "Builder", "t"), child("h", "Helper", "b"))).single().phases!!.single().members
        assertEquals(listOf("Builder" to 1, "Helper" to 2), members.map { it.title to it.depth })
        assertEquals(error, members[0].result)
        assertTrue(members[0].tellsMore)
    }

    private fun cards(agents: List<Subagent>, shells: List<ThreadShell>): List<AgentCard> {
        val runs = listOf(Run("r", 1, "running", requestedAt = 1, startedAt = 1))
        val tree = agentTree("t", runs, agents, shells, true)
        return AgentWriter("m", emptyMap()) { null }.cards(AgentsNow(true, tree, shells.associateBy { it.id }, ThreadCore(true, runs, agents, emptyMap()), emptySet()), null)
    }
}

/** The same on screen, and what a screen reader is told. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentPanelScreenTest {
    @Test fun `a folded family says what goes on inside and opens again`() {
        val stage = ThreadStage()
        try {
            val state = Script().apply { turn("Check the shop"); agent("Checkout review", null, "completed", "Handed out") }.state()
            val shell = Script.shell().let { shell ->
                shell.copy(threads = shell.threads + listOf(
                    child("childa1", "Checkout review", "t"), child("cart", "Cart tests", "childa1", "running"), child("tax", "Tax tests", "childa1", "failed"),
                ).associateBy { it.id })
            }
            stage.show(shell, state)
            stage.host.openAgents()
            stage.turn(900)
            assertTrue(stage.words().toString(), stage.sees("2 subagents"))
            assertEquals("Open" to "Show fewer agents", stage.told("2 subagents").let { it.second to it.third })
            stage.shot("agents-family-open")
            stage.tap("2 subagents")
            val folded = "2 subagents · Running 1 · Failed 1"
            assertTrue(stage.words().toString(), stage.sees(folded))
            assertEquals("Closed" to "Show agents", stage.told(folded).let { it.second to it.third })
            assertFalse(stage.words().toString(), stage.words().any { it.startsWith("Cart tests, ") })
            stage.shot("agents-family-folded")
            stage.tap(folded)
            assertTrue(stage.sees { it.startsWith("Cart tests, ") })
            stage.tap("Active")
            assertTrue(stage.sees("Started by Checkout review"))
            val row = stage.words().last { it.startsWith("Cart tests, ") }
            assertTrue(row, "Started by Checkout review" in row)
            stage.tap(row)
            assertEquals("cart", (stage.opened.last() as Route.Thread).threadId)
        } finally { stage.end() }
    }

    @Test fun `a long result opens in place and closes again`() {
        val stage = ThreadStage()
        try {
            val last = "Nothing is left to fix."
            val result = "All totals add up.\n\n" + "Each receipt was compared line by line. ".repeat(20).trim() + "\n\n" + last
            val state = Script().apply { turn("Check the shop"); agent("Receipt review", null, "completed", result) }.state()
            val shell = Script.shell().let { it.copy(threads = it.threads + ("childa1" to child("childa1", "Receipt review", "t"))) }
            stage.show(shell, state)
            stage.host.openAgents()
            stage.turn(900)
            assertFalse(stage.words().toString(), last in stage.words())
            stage.tap("Show details")
            assertTrue(stage.words().toString(), stage.sees(last))
            assertTrue("read in one go", stage.words().any { it.startsWith("Receipt review, ") && last in it })
            stage.shot("agents-result")
            stage.tap("Hide details")
            assertTrue(stage.sees("Show details"))
            assertFalse(last in stage.words())
        } finally { stage.end() }
    }

    @Test fun `a provider's agent names its parent and leads back to it`() {
        val stage = ThreadStage()
        try {
            val shell = Script.shell().let { shell ->
                val own = shell.threads.getValue("t").copy(lineage = Lineage("lead", "subagent"), creationSource = "provider")
                shell.copy(threads = mapOf("t" to own, "lead" to child("lead", "Release checks", "none").copy(lineage = Lineage())))
            }
            stage.show(shell, Script().apply { turn("Check the cart") }.state())
            stage.turn(900)
            assertTrue(stage.words().toString(), stage.sees("Started by Release checks"))
            stage.shot("agents-parent")
            stage.tap("Open parent, Release checks")
            val opened = stage.opened.last() as Route.Thread
            assertEquals("lead" to "Release checks", opened.threadId to opened.title)
        } finally { stage.end() }
    }
}
