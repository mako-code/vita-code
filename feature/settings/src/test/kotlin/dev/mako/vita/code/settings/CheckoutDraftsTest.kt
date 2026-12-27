package dev.mako.vita.code.settings

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.str
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Two folders of the same repository are managed under one entry in Settings. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h1800dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CheckoutDraftsTest {
    private val tool = ToolMac()
    private lateinit var stage: ToolStage
    private val projectIds = listOf("north", "south")

    @After fun close() {
        if (::stage.isInitialized) stage.end()
        tool.close()
    }

    private fun open(refuseLast: Boolean = false): ToolStage {
        val mac = tool.mac
        mac.projects = projectIds.map { id ->
            """{"id":"$id","title":"Garden","workspaceRoot":"/work/$id","repositoryIdentity":{"canonicalKey":"garden"},"createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}"""
        }
        var asked = 0
        mac.answers["projects.mutate"] = {
            if (refuseLast && ++asked == 2) throw Refusal("ProjectError", "Checkout is in use")
            json("{}")
        }
        stage = ToolStage("/${SettingsPages.Projects}/garden", tool, more = {
            for (id in projectIds) drafts.open(Drafts.task(id)).apply {
                place = TaskPlace(mac.id, id, newWorktree = true, branch = "orchard", branchChosen = true)
                setText("Work for $id")
            }
        })
        stage.until("both checkouts") { stage.row("Remove everywhere") != null }
        return stage
    }

    private fun ToolStage.verifyBoth() {
        val removes = heard("projects.mutate")
        val removed = removes.first()["projectId"].str()!!
        val kept = projectIds.single { it != removed }
        assertEquals("project.delete", removes.first()["type"].str())
        assertNotNull(removes.first()["expectedThreadIds"])
        assertNotNull(removes.first()["snapshotSequence"])
        for (id in projectIds) {
            val draft = page.graph.drafts.open(Drafts.task(id))
            assertEquals("Work for $id", draft.string)
            assertEquals(kept, draft.place?.projectId)
            assertEquals("orchard", draft.place?.branch)
        }
    }

    @Test fun `removing a checkout moves its unsent tasks to the remaining folder`() = with(open()) {
        touch("Remove this checkout")
        until("confirm") { row("Remove") != null }
        assertTrue(says("Unsent tasks move to a remaining checkout"))
        page.shot("checkout-remove")
        touch("Remove")
        until("moved to the remaining folder") {
            val removed = heard("projects.mutate").firstOrNull()?.get("projectId").str()
            removed != null && page.graph.drafts.open(Drafts.task(removed)).place?.projectId == projectIds.single { it != removed }
        }
        verifyBoth()
    }

    @Test fun `removing everywhere keeps drafts when the second checkout refuses`() = with(open(refuseLast = true)) {
        touch("Remove everywhere")
        until("confirm") { row("Remove") != null }
        touch("Remove")
        until("refusal") { says("Checkout is in use") }
        assertEquals(2, heard("projects.mutate").size)
        verifyBoth()
    }

    @Test fun `removing every checkout clears the matching tasks once all requests succeed`() = with(open()) {
        touch("Remove everywhere")
        until("confirm") { row("Remove") != null }
        assertTrue(says("deletes unsent tasks"))
        touch("Remove")
        until("every checkout is gone") { heard("projects.mutate").size == 2 && projectIds.all { page.graph.drafts.open(Drafts.task(it)).blank } }
        assertTrue(projectIds.all { page.graph.drafts.open(Drafts.task(it)).place == null })
    }

    @Test fun `an open confirmation closes if checkout membership changes`() = with(open()) {
        touch("Remove everywhere")
        until("confirm") { row("Remove") != null }
        val host = page.graph.environments.connections.value!!.single()
        val previous = host.shell.value
        val copy = previous.projects.getValue("north").copy(id = "west", workspaceRoot = "/work/west")
        host.set("_shell", previous.copy(projects = previous.projects + ("west" to copy)))
        until("a third checkout") { says("3 checkouts") }
        assertTrue("the confirmation no longer describes this project", row("Remove") == null)
        assertTrue(heard("projects.mutate").isEmpty())
    }
}
