package dev.mako.vita.code.thread

import dev.mako.vita.protocol.SubagentWorkflow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val Memory = "Context: 38% full"

/** The memory in the header, and the agents in the message box, in a whole chat. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatControlsTest {
    private val stage = ThreadStage()
    @After fun close() = stage.end()

    private fun talk() = Script().apply { turn("Go on"); say("Done."); done() }

    @Test fun `the memory stands beside the tools and opens`() = with(stage) {
        show(Script.shell(), talk().state())
        assertTrue("${words()}", sees(Memory)); shot("chat-controls")
        val ring = places(Memory).single()
        val tools = places("Chat tools").last()
        assertTrue("$ring before $tools", ring.right <= tools.left + 1)
        assertEquals("on one line", tools.center.y, ring.center.y, 1f)
        tap(Memory)
        assertTrue("the usage card says it too: ${words()}", words().count { it == Memory } > 1)
    }

    @Config(qualifiers = "w320dp-h640dp-420dpi")
    @Test fun `at 320 dp the name and both header controls fit without the decorative tile`() = with(stage) {
        show(Script.shell(), talk().state())
        assertTrue(sees("Chat tools") && sees("Smooth chats list"))
        // The gallery gives its place to the name, and is still among the tools.
        assertTrue(!sees("Chat gallery"))
        val ring = places(Memory).single()
        val title = places("Smooth chats list").last()
        val tools = places("Chat tools").last()
        assertTrue("$title before $ring", title.width > 0 && title.right <= ring.left + 1)
        assertTrue("$ring before $tools", ring.right <= tools.left + 1)
        shot("chat-controls-small")
        tap("Chat tools")
        assertTrue("${words()}", "Gallery" in words())
    }

    @Test fun `the message box leads to the agents, also when they are done`() = with(stage) {
        val script = Script().apply { turn("Go on"); agent("Look for slow rows", null) }
        // Agents without threads of their own, so that no list has to know them.
        fun wire() = script.state().let { state -> state.copy(subagents = state.subagents.map { it.copy(childThreadId = null) }) }
        show(Script.shell(), wire())
        assertTrue("${words()}", sees("Agents, 1 of 1 agent working"))
        assertTrue("Agents" !in words())
        tap("Agents, 1 of 1 agent working")
        assertTrue("${words()}", sees("Agents"))
        goBack()
        script.agents[0] = script.agents[0].copy(status = "completed", completedAt = System.currentTimeMillis())
        script.done()
        state(wire())
        assertTrue("${words()}", sees("Agents, 1 in history"))
        tap("Agents, 1 in history")
        assertTrue("${words()}", sees("Agents"))
    }

    @Test fun `the message box and chat title count people in a workflow`() = with(stage) {
        val script = Script().apply { turn("Go on"); agent("Prepare release", null) }
        val flow = SubagentWorkflow(
            name = "Release", phases = listOf(SubagentWorkflow.Phase(0, "Verify")),
            agents = listOf(
                SubagentWorkflow.Agent(0, "Build", state = "completed", phaseIndex = 0),
                SubagentWorkflow.Agent(1, "Phones", state = "running", phaseIndex = 0),
                SubagentWorkflow.Agent(2, "Tablets", state = "running", phaseIndex = 0),
            ),
        )
        script.agents[0] = script.agents[0].copy(childThreadId = null, workflow = flow)
        val shell = Script.shell()
        show(shell, script.state().copy(providerSessions = emptyList()))
        assertTrue(words().toString(), sees("Agents, 2 of 3 agents working"))
        assertTrue(words().toString(), words().none { it.startsWith("Starting") })
        tap(shell.threads.getValue("t").title)
        assertEquals("2 running", told("Agents").second)
        tap("Agents")
        assertTrue(words().toString(), sees("Active 2 · History 1"))
        goBack()

        val ended = Script().apply {
            turn("Go on")
            agent("Prepare release", null, status = "completed")
            agents[0] = agents[0].copy(childThreadId = null, workflow = flow)
            say("The release checks passed.")
            done()
        }
        state(ended.state())
        assertTrue(words().toString(), sees("Agents, 3 in history"))
        assertTrue(words().toString(), sees("3 agents"))
        tap(words().single { it.startsWith("Worked for") })
        assertTrue(words().toString(), sees("Show agents"))
        assertTrue(words().toString(), "3 agents" in words())
        tap("Show agents")
        assertTrue(words().toString(), sees("3 agents finished"))
        goBack()
        tap(shell.threads.getValue("t").title)
        assertEquals("3", told("Agents").second)
    }
}
