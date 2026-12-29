package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Lineage
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.WorkflowPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class AgentBoardTest {
    private fun card(key: String, started: Long?, ended: Long? = null, depth: Int = 0, phases: List<PhaseCard>? = null) = AgentCard(
        key, depth, key, if (ended == null) ThreadStatus.Working else ThreadStatus.Ready, "", "", null, started, ended, ended == null,
        AgentPlace("m", key), phases = phases, completed = ended != null,
    )

    @Test fun `filters match people and results even inside folded families`() {
        val root = card("review", 1, 4).copy(result = "Verified checkout")
        val child = card("cart", 2, depth = 1)
        val board = agentBoard(listOf(root, child), emptySet())
        assertEquals(listOf(root), board.sections.single().folded(setOf("review")))
        assertEquals("cart", board.visible(AgentFilter.Active, "", emptySet()).single().cards.single().key)
        assertEquals("review", board.visible(AgentFilter.History, " CHECKOUT ", emptySet()).single().cards.single().key)
        assertTrue(board.visible(AgentFilter.History, "cart", emptySet()).isEmpty())
    }

    @Test fun `the launch instructions never become a multiline role`() {
        assertEquals("Design agent", agentHeading("Act as the design sub-agent for this task.\n\nPrivate defensive engineering"))
        assertEquals("Review settings", agentHeading("Review\n  settings"))
    }

    @Test fun `Now never backfills completed work and puts requests first`() {
        val history = List(316) { card("ended$it", 1, 2) }
        assertTrue(activeAgents(history, emptySet()).isEmpty())
        val running = card("running", 3)
        val blocked = card("blocked", 4, 5)
        val parked = card("standby", 1).copy(status = ThreadStatus.Waiting, running = false)
        val all = history + parked + running + blocked
        val asking = setOf("m:blocked")
        assertEquals(listOf(blocked, running, parked), activeAgents(all, asking))
        val board = agentBoard(all, asking)
        assertEquals(history.size, board.ended)
        assertEquals(listOf(BoardPart.Asks, BoardPart.Running, BoardPart.Waiting),
            board.visible(AgentFilter.Active, "", asking).map { it.part })
    }

    @Test fun `a thousand nested agents stay searchable and respect folded ancestors`() {
        val cards = List(1_000) { card("agent$it", it.toLong(), it.toLong() + 1, depth = it) }
        val board = agentBoard(cards, emptySet())
        assertEquals(1_000, board.done)
        assertEquals(cards.dropLast(1).map { it.key }.toSet(), board.sections.single().families(emptySet()).keys)
        assertEquals(cards.take(501), board.sections.single().folded(setOf("agent500")))
        val match = board.visible(AgentFilter.History, "AGENT999", emptySet()).single().cards.single()
        assertEquals(cards.last().copy(depth = 0), match)
    }

    private fun AgentBoard.keys() = sections.associate { section -> section.part to section.cards.map { it.key } }

    @Test
    fun `news of an agent at work moves no row`() {
        val old = card("old", 1)
        val new = card("new", 2)
        val starts = card("starts", null)
        val expected = mapOf(BoardPart.Running to listOf("starts", "new", "old"))
        // The tree puts whoever had the last news first.
        assertEquals(expected, agentBoard(listOf(old, new, starts), emptySet()).keys())
        assertEquals(expected, agentBoard(listOf(new, starts, old.copy(detail = "Runs the tests")), emptySet()).keys())
    }

    @Test
    fun `whoever asks comes first and those that ended last`() {
        val board = agentBoard(listOf(card("works", 5), card("asks", 1), card("early", 1, 3), card("late", 2, 8)), setOf("m:asks"))
        assertEquals(listOf(BoardPart.Asks, BoardPart.Running, BoardPart.Ended), board.sections.map { it.part })
        assertEquals(listOf(listOf("asks"), listOf("works"), listOf("late", "early")), board.sections.map { section -> section.cards.map { it.key } })
        assertEquals(2 to 4, board.done to board.total)
    }

    @Test
    fun `a family stays together under what its busiest member does`() {
        val board = agentBoard(listOf(card("parent", 1, 4), card("over", 2, 3, depth = 1), card("busy", 2, depth = 1), card("alone", 5, 6)), emptySet())
        assertEquals(mapOf(BoardPart.Running to listOf("parent", "busy", "over"), BoardPart.Ended to listOf("alone")), board.keys())
        assertEquals("only one of the family works", 1, board.sections[0].count)
    }

    @Test
    fun `a workflow asks for its members and counts as many as it has`() {
        val members = listOf(card("one", 1, 2, depth = 1), card("two", 1, depth = 1))
        val phase = PhaseCard("0", "Build", "1/2", WorkflowPhase.Tone.Working, members, WorkflowPhase("0", "Build", emptyList(), 1, WorkflowPhase.Tone.Working))
        val first = card("flow", 1, phases = emptyList())
        val waiting = agentBoard(listOf(first), emptySet())
        assertEquals(1, waiting.total)
        assertEquals(listOf(first), waiting.visible(AgentFilter.Active, "", emptySet()).single().cards)
        val board = agentBoard(listOf(first.copy(phases = listOf(phase))), setOf("m:two"))
        assertEquals(mapOf(BoardPart.Asks to listOf("flow")), board.keys())
        assertEquals(1 to 2, board.done to board.total)
        assertEquals(1, board.sections.single().count)

        val active = phase.copy(members = members + card("three", 2, depth = 1))
        val batch = first.copy(phases = listOf(active))
        val live = agentBoard(listOf(batch), emptySet())
        assertEquals(2, live.sections.single().count)
        assertEquals(2, live.visible(AgentFilter.Active, "", emptySet()).single().count)
        val blocked = agentBoard(listOf(batch), setOf("m:two", "m:three"))
        assertEquals(2, blocked.sections.single().count)

        // The workflow itself may still be marked as running after all its members finish.
        val done = agentBoard(listOf(first.copy(phases = listOf(phase.copy(members = members.take(1))))), emptySet())
        assertEquals(BoardPart.Ended, done.sections.single().part)
        assertEquals(1, done.sections.single().count)
    }
}

/** The sheet as it is drawn, on a phone of the usual size and on a small one with large words. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentsSheetTest {
    private fun sheet(font: Float, name: String, check: (ThreadStage) -> Unit) {
        val script = Script().apply {
            turn("Check the checkout flow")
            agent("Receipt review", null, status = "completed", result = "All totals add up")
            told("Delegated task “Receipt review” finished", "delegated_task", child = state().subagents.single().childThreadId)
            agent("Cart tests", "Checking the empty state")
        }
        val state = script.state().let { state -> state.copy(subagents = state.subagents.map { it.copy(origin = "app_owned") }) }
        val shell = Script.shell().let { shell ->
            // A finished agent without a thread counts as deleted.
            shell.copy(threads = shell.threads + state.subagents.associate { agent ->
                val id = agent.childThreadId!!
                id to ThreadShell(id, "p", agent.title!!, ModelSelection("claude", "claude-opus-5-6"), lineage = Lineage("t", "subagent"), createdAt = 1)
            })
        }
        val stage = ThreadStage(font = font)
        try {
            stage.show(shell, state)
            stage.turn(850)
            assertEquals(stage.words().toString(), 1, stage.words().count { it == "Receipt review" })
            stage.host.openAgents()
            stage.turn(900)
            assertTrue(stage.words().toString(), stage.sees("Active 1 · History 1"))
            stage.shot(name)
            check(stage)
        } finally {
            stage.end()
        }
    }

    private fun ThreadStage.row(title: String) = words().last { it.startsWith("$title, ") }

    private fun stops(stage: ThreadStage) {
        val stop = stage.places("Stop Cart tests").last()
        assertTrue("Stop is in reach: $stop", stop.width > 0 && stop.height > 0 && stop.right <= stage.root.width)
        stage.tap("Stop Cart tests")
        assertTrue(stage.sees("Stop this agent?"))
    }

    @Test
    @Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
    fun `those at work stand over those that ended`() = sheet(1f, "agents-sheet") { stage ->
        val tops = listOf("Running", stage.row("Cart tests"), "Ended", stage.row("Receipt review")).map { stage.places(it).last().top }
        assertEquals("in the order of what they need", tops.sorted(), tops)
        stage.tap(stage.row("Receipt review"))
        assertEquals("childa1", (stage.opened.last() as Route.Thread).threadId)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
    fun `an agent at work can be stopped`() = sheet(1f, "agents-sheet-stop", ::stops)

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h640dp-320dpi", application = Application::class)
    fun `large words on a small phone keep every action`() = sheet(2f, "agents-sheet-large", ::stops)
}
