package dev.mako.vita.code.ui

import dev.mako.vita.code.ui.thread.Destination
import dev.mako.vita.code.ui.thread.MoveNeed
import dev.mako.vita.code.ui.thread.moveNeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What stands above the button that moves a thread to another computer. */
class MoveNeedTest {
    private val studio = Destination("studio", "Studio", reason = null, asksProject = false, projects = emptyList())
    private val asking = studio.copy(id = "asking", reason = "Choose a project.", asksProject = true)
    private val old = studio.copy(id = "old", reason = "Update it first.")

    private fun need(
        to: Destination? = studio, all: List<Destination> = listOf(studio, asking, old), online: Boolean = true, may: Boolean = true,
        waiting: Boolean = false, folders: Int = 0, chosen: Boolean = false, running: Boolean = false,
    ) = moveNeed(online, may, waiting, all, to, folders, chosen, running)

    @Test fun `each thing in the way is named only once those before it are settled`() {
        assertEquals(MoveNeed.Online, need(null, online = false, may = false, waiting = true, running = true))
        assertEquals(MoveNeed.Access, need(null, may = false, waiting = true, running = true))
        assertEquals("no computer can be chosen before that", MoveNeed.Message, need(null, waiting = true, running = true))
        assertEquals(MoveNeed.Computer, need(null, running = true))
        assertEquals(MoveNeed.Turn, need(running = true))
        assertNull(need())
    }

    @Test fun `a computer that cannot take the thread says why`() {
        assertEquals(MoveNeed.Reason, need(old, listOf(old)))
        assertEquals(MoveNeed.Able, need(null, listOf(old, old.copy(id = "older"))))
    }

    @Test fun `a project is asked for only where the computer wants one`() {
        assertEquals(MoveNeed.Project, need(asking))
        assertEquals(MoveNeed.Folder, need(asking, folders = 2))
        assertNull(need(asking, folders = 2, chosen = true))
    }

    @Test fun `only a running turn leaves the button on`() =
        assertEquals(listOf(MoveNeed.Turn), MoveNeed.entries.filterNot { it.holds })
}
