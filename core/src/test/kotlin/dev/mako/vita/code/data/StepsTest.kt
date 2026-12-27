package dev.mako.vita.code.data

import dev.mako.vita.protocol.LatestMessage
import dev.mako.vita.protocol.Lineage
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ThreadShell
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class StepsTest {
    private fun thread(id: String, items: Int, works: Boolean = true, said: String? = null) =
        ThreadShell(id, "p", id, ModelSelection("i", "m"), createdAt = 0, itemCount = items, activeRunId = if (works) "r" else null, latestVisibleMessage = said?.let { LatestMessage(it, "assistant", "Done.", 0) })

    private fun shell(vararg threads: ThreadShell, live: Boolean = true) = Shell(threads = threads.associateBy { it.id }, live = live)

    private fun steps(vararg shells: Shell, only: String? = null) = runBlocking { shells.asList().asFlow().steps(only).toList() }

    @Test
    fun `whatever a working agent adds is a step, and words count twice`() {
        assertEquals("nothing is known of what was before", emptyList<Int>(), steps(shell(thread("a", 40))))
        assertEquals(listOf(1, 3), steps(shell(thread("a", 4)), shell(thread("a", 5)), shell(thread("a", 7, said = "m"))))
        assertEquals("both agents", listOf(3), steps(shell(thread("a", 4), thread("b", 1)), shell(thread("a", 5), thread("b", 3))))
        assertEquals("a word more is no step", emptyList<Int>(), steps(shell(thread("a", 4, said = "m")), shell(thread("a", 4, said = "m").copy(updatedAt = 5))))
        assertEquals("nobody works", emptyList<Int>(), steps(shell(thread("a", 4, works = false)), shell(thread("a", 6, works = false))))
        assertEquals("one that has only just come", emptyList<Int>(), steps(shell(), shell(thread("a", 6))))
    }

    @Test
    fun `what happened while the computer was away is not told afterwards`() {
        assertEquals(listOf(1), steps(shell(thread("a", 4)), shell(thread("a", 4), live = false), shell(thread("a", 30)), shell(thread("a", 31))))
    }

    @Test
    fun `a chat hears only its own agent, also one that stands in no list`() {
        assertEquals(listOf(2), steps(shell(thread("a", 4), thread("b", 1)), shell(thread("a", 4), thread("b", 3)), shell(thread("a", 9), thread("b", 3)), only = "b"))
        val child = Lineage(parentThreadId = "a", relationshipToParent = "subagent")
        val before = shell(thread("c", 1).copy(lineage = child))
        val after = shell(thread("c", 2).copy(lineage = child))
        assertEquals("not on Home", if (child.listed) listOf(1) else emptyList(), steps(before, after))
        assertEquals(listOf(1), steps(before, after, only = "c"))
    }
}
