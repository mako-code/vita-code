package dev.mako.vita.code.settings

import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.str
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Checks tell an account without access from a computer that is not there, and say whose account was asked. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h2400dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccessChecksTest {
    private val tool = ToolMac()
    private var stage: ToolStage? = null

    @After fun close() {
        stage?.end()
        tool.close()
    }

    private fun tracker(vararg answers: String): Pair<Access, List<JsonObject>> {
        val asked = ArrayList<JsonObject>()
        val access = runBlocking { trackerAccess("linear", "p") { _, input -> asked += input; json(answers[asked.lastIndex]) } }
        return access to asked
    }

    @Test fun `a failure of the repository's own issues is not blamed on the tracker`() {
        val both = """"trackers":[{"tracker":"github","host":"github.com","configured":true},{"tracker":"linear","host":"linear.app","configured":true}]"""
        val error = """"errors":[{"projectId":"p","message":"No such team"}]"""
        val (fine, asked) = tracker("{$both,$error}", """{$both,"errors":[]}""")
        assertEquals(Access.Granted("p"), fine)
        assertEquals(listOf(null, "linear.app"), asked.map { it["host"].str() })
        assertEquals(Access.Refused("No such team"), tracker("{$both,$error}", "{$both,$error}").first)
        assertEquals(1, tracker("""{$both,"errors":[]}""").second.size)
    }

    @Test fun `missing credentials are missing access, and a lost connection is not`() {
        assertEquals(Access.Refused("Sign in again"), tracker("""{"trackers":[{"tracker":"linear","host":"linear.app","configured":false,"detail":"Sign in again"}],"errors":[]}""").first)
        assertEquals(Access.Away, runBlocking { trackerAccess("linear", "p") { _, _ -> throw IOException("gone") } })
        assertEquals(Access.Away, runBlocking { repositoryAccess("github", "a/b") { _, _ -> throw IOException("gone") } })
        assertEquals(Access.Refused("Not found"), runBlocking { repositoryAccess("github", "a/b") { _, _ -> error("Not found") } })
    }

    @Test fun `the checked out branch is the current one, if there is any`() {
        assertEquals("work", currentBranch(json("""{"refs":[{"name":"main","current":false},{"name":"work","current":true}]}""")))
        assertNull(currentBranch(json("""{"refs":[{"name":"main","current":false}]}""")))
        assertNull(currentBranch(null))
    }

    private val garden = """{"id":"g","title":"Garden","workspaceRoot":"/work/garden","repositoryIdentity":{"canonicalKey":"garden","provider":"github","owner":"sam","name":"garden"},"createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}"""

    @Test fun `a code host names its account and computer, and looks a repository up only when asked`() {
        tool.mac.projects = listOf(garden)
        tool.mac.answers["server.discoverSourceControl"] = { json("""{"sourceControlProviders":[{"kind":"github","label":"GitHub","status":"available","auth":{"status":"authenticated","account":"sam"}}]}""") }
        var found = true
        tool.mac.answers["sourceControl.lookupRepository"] = { if (found) json("""{"provider":"github","nameWithOwner":"sam/garden","url":"https://github.com/sam/garden","sshUrl":"x"}""") else throw Refusal("SourceControlRepositoryError", "Not found there") }
        with(ToolStage("/${SettingsPages.Hosts}", tool).also { stage = it }) {
            until("the host") { row("GitHub") != null }
            assertTrue(says("Signed in as sam · ${StandInMac.Label}"))
            touch("GitHub")
            assertTrue(heard("sourceControl.lookupRepository").isEmpty())
            touch("Check access")
            until("the answer") { says("${StandInMac.Label} can open sam/garden.") }
            assertEquals("sam/garden", heard("sourceControl.lookupRepository").single()["repository"].str())
            found = false
            touch("Check access")
            until("the refusal") { says("can’t open sam/garden. Not found there") }
        }
    }

    @Test fun `a project says where it is before what can be set for it`() {
        tool.mac.projects = listOf(garden)
        tool.mac.answers["vcs.listRefs"] = { json("""{"refs":[{"name":"orchard","current":true,"isDefault":false}],"isRepo":true}""") }
        with(ToolStage("/${SettingsPages.Projects}/garden", tool).also { stage = it }) {
            until("the branch") { page.spoken().any { StandInMac.Label in it && "/work/garden" in it && "orchard" in it } }
            assertTrue(page.top("/work/garden") < page.top("Name"))
            assertEquals("/work/garden", heard("vcs.listRefs").first()["cwd"].str())
        }
    }
}
