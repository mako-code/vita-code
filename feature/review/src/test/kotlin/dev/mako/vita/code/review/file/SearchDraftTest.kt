package dev.mako.vita.code.review.file

import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.ThreadShell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchDraftTest {
    private val shop = ProjectShell("p", "Shop", workspaceRoot = "/shop", createdAt = 1)
    private val work = ThreadShell("t", "p", "Cart", ModelSelection("codex", "m"), worktreePath = "/staging", createdAt = 1)
    private val shell = Shell(projects = mapOf("p" to shop), threads = mapOf("t" to work), live = true)

    @Test fun `a nested search belongs to the chat's current worktree`() {
        val route = Route.Files("mac", "/staging/lib/", "t")
        assertEquals(SearchDestination("p", "lib/"), route.destination(shell, null))
        assertNull(route.copy(cwd = "/staging-old/lib").destination(shell, null))
        assertNull(route.copy(cwd = "/shop").destination(shell, null))
        assertNull(route.destination(shell.copy(live = false), null))
        assertNull(route.destination(shell.copy(threads = emptyMap()), null))
        assertNull(route.destination(shell.copy(threads = mapOf("t" to work.copy(archivedAt = 2))), null))
    }

    @Test fun `a task draft cannot be moved to another project or computer by a stale search`() {
        val route = Route.Files("mac", "/shop", taskDraftKey = "task:one")
        val place = TaskPlace("mac", "p")
        assertEquals(SearchDestination("p", ""), route.destination(shell, place))
        assertNull(route.destination(shell, null))
        assertNull(route.destination(shell, place.copy(projectId = "other")))
        assertNull(route.destination(shell, place.copy(environmentId = "other")))
        assertNull(route.destination(shell, place.copy(worktreePath = "/staging")))
        assertNull(route.copy(taskDraftKey = "thread:mac/t").destination(shell, place))
    }

    @Test fun `a folder without a draft can start a task only for a unique active project`() {
        val route = Route.Files("mac", "/shop")
        assertEquals(SearchDestination("p", ""), route.destination(shell, null))
        assertNull(route.copy(cwd = "/missing").destination(shell, null))
        assertNull(route.destination(shell.copy(projects = mapOf("p" to shop, "q" to shop.copy(id = "q"))), null))
    }
}
