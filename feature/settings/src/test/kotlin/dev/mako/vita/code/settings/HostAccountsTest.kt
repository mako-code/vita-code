package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.obj
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Choosing between the accounts of a code host, as somebody does it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h2400dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HostAccountsTest {
    private val tokens = """"tokens":{"ghe.acme.test":{"redacted":true}}"""
    private var login = "sam"
    private var appSignIn = false
    private val tool = ToolMac(more = """{"sourceControlHosts":{"github":{$tokens}}}""")
    private var stage: ToolStage? = null
    private var accounts: String? = """[
        {"host":"github.com","account":"sam","active":true,"authenticated":true},
        {"host":"github.com","account":"sam-work","active":false,"authenticated":true}]"""

    init {
        tool.mac.projects = listOf(
            """{"id":"g","title":"Garden","workspaceRoot":"/work/garden","repositoryIdentity":{"canonicalKey":"github.com/acme/garden","provider":"github","owner":"Acme","name":"garden"},"createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}""",
        )
        tool.mac.answers["server.discoverSourceControl"] = {
            json("""{"sourceControlProviders":[{"kind":"github","label":"GitHub","status":"available","appSignIn":$appSignIn,"auth":{"status":"authenticated","account":"$login"${accounts?.let { ",\"accounts\":$it" }.orEmpty()}}}]}""")
        }
        tool.mac.answers["server.getConfig"] = { tool.mac.config }
        // Replaces the fields of a host that were sent and keeps the others, as the real one does.
        tool.mac.answers["server.updateSettings"] = { asked ->
            val settings = tool.mac.config["settings"].obj()!!
            val old = settings["sourceControlHosts"].obj()!!["github"].obj()!!
            val sent = asked["patch"].obj()!!["sourceControlHosts"].obj()!!["github"].obj()!!
            val next = JsonObject(settings + ("sourceControlHosts" to JsonObject(mapOf("github" to JsonObject(old + sent)))))
            tool.mac.config = JsonObject(tool.mac.config + ("settings" to next))
            next
        }
    }

    @After fun close() {
        stage?.end()
        tool.close()
    }

    private fun open() = ToolStage("/${SettingsPages.Hosts}", tool).also {
        stage = it
        it.until("the host") { it.row("GitHub") != null }
        it.touch("GitHub")
    }

    private val github get() = tool.mac.config["settings"].obj()!!["sourceControlHosts"].obj()!!["github"].obj()!!
    private val saved get() = github["hosts"].obj()?.get("github.com")
    private fun ToolStage.choose(name: String) {
        page.menu!!.groups.flatten().filterIsInstance<Act>().single { it.name == name }.run()
        page.turn(20)
    }
    private fun ToolStage.isOff(name: String) = row(name)?.config?.getOrNull(SemanticsProperties.Disabled) != null

    @Test fun `another account becomes the default and leaves the tokens alone`() {
        with(open()) {
            until("the accounts") { state("Default account") == "Active gh account (sam)" }
            touch("Default account")
            choose("sam-work")
            until("it is saved") { saved == json("""{"account":"sam-work","enabled":true}""") }
            until("it shows") { state("Default account") == "sam-work" }
            assertEquals(setOf("hosts"), heard("server.updateSettings").single()["patch"].obj()!!["sourceControlHosts"].obj()!!["github"].obj()!!.keys)
            assertEquals(json("{$tokens}")["tokens"], github["tokens"])
        }
    }

    @Test fun `an owner gets an account of its own, changes it and gives it up`() {
        with(open()) {
            until("the overrides") { row("Add override") != null }
            touch("Add override")
            assertTrue(says("Acme/garden"))
            touch("Acme")
            assertTrue(heard("server.updateSettings").isEmpty())
            touch("sam-work")
            until("it is saved") { saved == json("""{"owners":{"acme":"sam-work"},"enabled":true}""") }
            // On the test stage a second sheet takes the place of the first.
            touch("GitHub")
            until("its row") { state("Acme") == "sam-work" && !isOff("Acme") }
            touch("Acme")
            choose("sam")
            until("it changed") { saved == json("""{"owners":{"acme":"sam"},"enabled":true}""") && !isOff("Acme") }
            touch("Acme")
            choose("Remove override")
            until("it is gone") { saved == null && row("Acme") == null }
        }
    }

    @Test fun `a repository uses the explicitly selected third account`() {
        accounts = accounts!!.dropLast(1) + """,{"host":"github.com","account":"sam-extra","authenticated":true}]"""
        with(open()) {
            until("the overrides") { row("Add override") != null }
            touch("Add override")
            touch("Acme/garden")
            assertTrue(heard("server.updateSettings").isEmpty())
            touch("sam-extra")
            until("the exact account is saved") { saved == json("""{"repositories":{"acme/garden":"sam-extra"},"enabled":true}""") }
            assertEquals(1, heard("server.updateSettings").size)
        }
    }

    @Test fun `a refused change is told and changes nothing`() {
        tool.mac.answers["server.updateSettings"] = { throw Refusal("ServerSettingsError", "The disk is full") }
        with(open()) {
            until("the switch") { state("Use this host") == "On" }
            touch("Use this host")
            until("the reason") { says("The disk is full") }
            assertEquals("On", state("Use this host"))
            assertNull(saved)
        }
    }

    @Test fun `a phone that may not change settings only sees the accounts`() {
        tool.mac.scopes = Scope.entries.filter { it != Scope.SettingsWrite }.map { it.wire }
        with(open()) {
            until("the accounts") { row("Use this host") != null }
            assertTrue(isOff("Use this host"))
            assertTrue(isOff("Add override"))
            assertTrue(says("This phone may not change settings here."))
        }
    }

    @Test fun `an organization that manages code hosts is named`() {
        tool.mac.config = JsonObject(tool.mac.config + json("""{"managedPolicy":{"organization":"Acme Corp","lockedSettings":["sourceControlHosts"],"limits":{}}}"""))
        with(open()) {
            until("who decides") { says("Managed by Acme Corp") }
            assertTrue(isOff("Use this host"))
        }
    }

    @Test fun `an older server shows the page as before`() {
        accounts = null
        with(open()) {
            assertNotNull(row("Offer this host"))
            assertNull(row("Use this host"))
            assertNull(row("Scan again"))
        }
    }

    @Test fun `scan updates the open sheet and keeps the last usable list if the host goes missing`() {
        val both = accounts
        accounts = """[{"host":"github.com","account":"sam","active":true,"authenticated":true}]"""
        with(open()) {
            until("first account") { row("Use this host") != null }
            assertNull(row("Default account"))
            accounts = both
            login = "sam-work"
            touch("Scan again")
            until("header and picker") { says("Signed in as sam-work") && row("Default account") != null && !isOff("Scan again") }
            tool.mac.answers["server.discoverSourceControl"] = { json("""{"sourceControlProviders":[]}""") }
            touch("Scan again")
            until("error") { says("Couldn’t look for code hosts") }
            assertNotNull(row("Default account"))
            assertTrue(says("Signed in as sam-work"))
        }
    }

    @Test fun `a saved token takes priority over an app sign-in and CLI selections`() {
        appSignIn = true
        tool.mac.config = JsonObject(tool.mac.config + json("""{"settings":{"sourceControlHosts":{"github":{"tokens":{"github.com":{"redacted":true}},"signIns":{"github.com":{"redacted":true}}}}}}"""))
        with(open()) {
            until("token note") { says("The saved token takes priority") }
            assertFalse(says("The app sign-in takes priority"))
            tool.mac.config = JsonObject(tool.mac.config + json("""{"settings":{"sourceControlHosts":{"github":{"signIns":{"github.com":{"redacted":true}}}}}}"""))
            until("app note") { says("The app sign-in takes priority") }
            assertFalse(says("The saved token takes priority"))
        }
    }

    @Test fun `somebody who signs in on the computer looks again`() {
        accounts = "[]"
        with(open()) {
            until("the way to it") { says("gh auth login") }
            accounts = """[{"host":"github.com","account":"sam","active":true,"authenticated":true}]"""
            touch("Scan again")
            until("the account") { row("Use this host") != null }
            assertNull("one account needs no overrides", row("Add override"))
        }
    }
}
