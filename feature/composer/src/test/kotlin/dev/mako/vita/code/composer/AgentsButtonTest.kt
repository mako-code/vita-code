package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.mako.vita.code.testing.StandInMac
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Dense = 2.625f

private fun Stage.dock(environment: String, states: kotlinx.coroutines.flow.Flow<dev.mako.vita.protocol.ThreadState>, now: NowState) =
    show { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { ChatDock(environment, "t", states, now) } }

/** The way from the message box to the agents of a chat. */
internal class AgentsButtonTest : WritingTest() {
    private fun Stage.ways() = words().filter { it.startsWith("Agents, ") }

    @Test
    fun `one button leads to the agents, open and at rest, while they work and after`() = with(stage) {
        val now = NowState()
        var opened = 0
        now.openAgents = { opened++ }
        mac.thread("t", parts = "{${StandInMac.Running}}")
        dock(host.id, host.thread("t"), now)
        until("the field") { sees("Add something while it works") }; turn(700)
        assertEquals("none without agents", emptyList<String>(), ways())

        now.agents = DockAgents(5, 2); turn(700); shot("agents-open")
        assertEquals(listOf("Agents, 2 of 5 agents working"), ways())
        tap("Agents, 2 of 5 agents working"); assertEquals(1, opened)
        val place = place("Agents, ")
        assertTrue("a whole finger fits: $place", place.width >= 47 * Dense && place.height >= 47 * Dense)

        now.line = NowLine(NowLine.Kind.Working, "Editing ThreadList.kt"); now.reading = true; turn(1_200); shot("agents-slim")
        assertTrue(sees("Editing ThreadList.kt"))
        assertEquals("just one in the slim bar", listOf("Agents, 2 of 5 agents working"), ways())
        tap("Agents, 2 of 5 agents working"); assertEquals(2, opened)

        now.agents = DockAgents(5, 2, asks = 1); turn(500)
        assertEquals(listOf("Agents, 1 subagent needs you"), ways())

        now.agents = DockAgents(125, parked = 7); turn(500)
        assertEquals(listOf("Agents, Waiting · 7"), ways())
        assertTrue(sees("7"))

        now.agents = DockAgents(125, 103, parked = 7); turn(500)
        assertFalse(sees("99+"))
        assertTrue(sees("103"))

        now.agents = DockAgents(125); turn(500)
        assertFalse(sees("99+"))
        tap("Agents, 125 in history"); assertEquals("done, and still there", 3, opened)
        now.reading = false; turn(1_200); shot("agents-done")
        assertEquals(listOf("Agents, 125 in history"), ways())
        tap("Agents, 125 in history"); assertEquals(4, opened)
    }

    @Test
    fun `the memory is told to the header and is no control of the box`() = with(stage) {
        val now = NowState()
        mac.thread("t", """{"activeProviderThreadId":"pt"}""", """{${StandInMac.Finished},"providerThreads":[{"id":"pt","appThreadId":"t","contextUsage":{"usedTokens":170000,"maxTokens":200000}}]}""")
        dock(host.id, host.thread("t"), now)
        until("the memory") { now.memory != null }; turn(700)
        assertEquals(0.85f, now.memory!!.fraction!!, 0.001f)
        assertFalse("${words()}", sees("Context: "))
        now.openMemory(); until("what it means") { sees("Context: 85% full") }
    }
}

/** A small phone with the largest text. */
internal class NarrowAgentsButtonTest : WritingTest(look = "+w320dp-h640dp,2") {
    @Test
    fun `the controls stand side by side while an agent works and somebody writes`() = with(stage) {
        val now = NowState().apply { agents = DockAgents(12, 11) }
        mac.thread("t", parts = "{${StandInMac.Running}}")
        dock(host.id, host.thread("t"), now)
        until("the field during a live run") { sees("Reply") && sees("Stop") }; turn(700); shot("agents-narrow")
        fun apart() {
            val controls = listOf("Add photos or files", "Model:", "Agents, ").map(::place)
            controls.zipWithNext().forEach { (one, next) -> assertTrue("$one before $next", one.right <= next.left + 1) }
            assertTrue("$controls", controls.all { it.width > 30 * Dense })
        }
        apart()
        type("Now the settings"); turn(700); shot("agents-narrow-text")
        apart()
        assertTrue("${place("Agents, ")} before ${place("Stop")}", place("Agents, ").right <= place("Stop").left + 1)
    }
}
