package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-360dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AcpAccountTest {
    private val computer = ToolMac()
    private val mac get() = computer.mac
    private lateinit var screen: ToolStage
    private val search = "server.searchAcpRegistry"
    private val prepare = "server.prepareAcpRegistryAgent"
    private val write = "server.updateSettings"
    private val uninstall = "server.uninstallAcpRegistryManagedBinary"
    private val list = "server.listAcpRegistrySessions"
    private val bring = "server.importAcpRegistrySession"
    private val delete = "server.deleteAcpRegistrySession"
    private val watch = "provider.auth.subscribe"
    private val add = "Add an ACP agent"
    private val install = "Install on Studio Mac"
    private val entry = """{"name":"Sky","id":"sky","version":"2.1","distribution":"binary","integrity":"registry","authors":["Cloud"],"description":"Forecasts","license":"MIT"}"""
    private val registry = json("""{"agents":[$entry]}""")
    private val ready = json("""{"version":"2.1","distribution":"binary","prepared":true,"agentId":"sky"}""")
    private fun config(name: String = "Sky", source: String = "registry", extra: String = "", setup: String = "") = json("""
        {"settings":{"providerInstances":{"agent":{"driver":"acpRegistry","displayName":"$name","enabled":true,
         "config":{"source":"$source","agentId":"sky","keep":"this"}}$extra}},
         "providers":[{"driver":"acpRegistry","instanceId":"agent","displayName":"$name",
         "nativeSessions":{"canList":true,"canLoad":true,"canResume":true,"canDelete":true}$setup}]}
    """)
    private fun open(font: Float = 1f): ToolStage {
        mac.streams += watch
        mac.answers[watch] = { json("""{"instanceId":"agent","phase":"idle","methods":[]}""") }
        mac.answers[write] = { json("{}") }
        return ToolStage("/${SettingsPages.Providers}", computer, font = font).also { screen = it }
    }

    /** The Models section also offers this agent, further down the page. */
    private fun ToolStage.openAccount() {
        until("agent") { row("Sky") != null }
        val account = nodes().first {
            it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text == "Sky" &&
                it.config.getOrNull(SemanticsActions.OnClick) != null
        }
        account.config[SemanticsActions.OnClick].action!!()
        page.turn(50)
    }

    /** New agents of every kind begin at one row. The registry is one of the choices behind it. */
    private fun ToolStage.openRegistry() {
        until("the one way to add an agent") { row("Add an agent") != null }
        touch("Add an agent")
        until("the registry among the choices") { row(add) != null }
        touch(add)
    }

    private fun ToolStage.browse() {
        until("agent") { row("Sky") != null }
        assertEquals(0, mac.followed(watch))
        openAccount()
        until("sessions") { row("Agent sessions") != null }
        touch("Agent sessions")
        until("project") { row("Shop") != null }
        touch("Shop")
    }

    @After fun close() {
        if (::screen.isInitialized) screen.end()
        computer.close()
    }

    @Test fun `search retries and only the reviewed agent is downloaded and added to this computer`() {
        mac.config = json("""{"settings":{"providerInstances":{"acpRegistry_sky":{"driver":"claudeAgent"}}},"providers":[]}""")
        mac.answers[search] = { throw Refusal("Error", "private diagnostic") }
        mac.answers[prepare] = { ready }
        with(open()) {
            until("entry") { row("Add an agent") != null }
            assertTrue(heard(search).isEmpty())
            openRegistry()
            until("retry") { row("Try again") != null }
            assertFalse(says("private diagnostic"))
            mac.answers[search] = { registry }
            touch("Try again")
            until("registry") { row("Sky") != null }
            assertEquals(json("""{"query":"","limit":512}"""), heard(search).first())
            type("Search", "forecast")
            until("second response") { heard(search).last()["query"].str() == "forecast" && row("Sky") != null }
            page.shot("acp-registry")
            touch("Sky")
            until("confirmation") { says("third-party software") && says("SHA-256") && row(install) != null }
            assertTrue(heard(prepare).isEmpty())
            page.shot("acp-confirm")
            touch(install)
            until("created") { heard(write).isNotEmpty() && Nowhere.raised == null }
            assertEquals(json("""{"agentId":"sky"}"""), heard(prepare).single())
            val mutation = heard(write).single()["providerInstanceMutation"].obj()!!
            assertEquals("create", mutation["operation"].str())
            assertEquals("acpRegistry_sky_2", mutation["instanceId"].str())
            assertEquals(json("""{"driver":"acpRegistry","displayName":"Sky","enabled":true,"config":{"agentId":"sky","distribution":"auto"}}"""), mutation["instance"])
        }
    }

    @Test fun `the download must match the listing and the same registry agent may not be added twice`() {
        mac.config = json("""{"settings":{},"providers":[]}""")
        mac.answers[search] = { registry }
        mac.answers[prepare] = { json("""{"agentId":"sky","version":"3","distribution":"binary","prepared":true}""") }
        with(open(font = 2f)) {
            openRegistry()
            until("registry") { row("Sky") != null }
            touch("Sky")
            until("confirmation") { row(install) != null }
            touch(install)
            until("version changed") { says("match this listing") }
            mac.config = config()
            until("already added") { says("account or its settings changed") }
            assertTrue(heard(write).isEmpty())
            assertEquals(1, heard(prepare).size)
        }
    }

    private fun session(id: String, thread: String = "null", pending: Boolean = false) =
        """{"sessionId":"$id","cwd":"/repo","title":"Review $id","importedThreadId":$thread,"nativeHistoryPending":$pending}"""
    private fun sessions(items: String, next: String = "null") =
        json("""{"sessions":[$items],"nextCursor":$next,"canDelete":true,"canLoad":true,"canResume":true}""")

    @Test fun `an existing thread opens directly from a read only connection without importing or deleting`() {
        mac.config = config()
        mac.scopes = mac.scopes - Scope.ProvidersManage.wire - Scope.OrchestrationOperate.wire
        mac.answers[list] = { sessions(session("one", "\"live\"") + "," + session("two")) }
        with(open()) {
            browse()
            assertFalse(says(add))
            until("history") { row("Review one") != null }
            assertNull(row("Review two"))
            touch("Review one")
            until("can open") { row("Open chat") != null }
            assertNull(row("Delete"))
            touch("Open chat")
            until("navigated") { Nowhere.opened.lastOrNull() == Route.Thread(StandInMac.Id, "live", "Review one") }
            assertTrue(heard(bring).isEmpty() && heard(delete).isEmpty() && heard(watch).isEmpty())
        }
    }

    @Test fun `page two uses the same computer and project and finishes a partial history`() {
        mac.config = config()
        mac.answers[list] = { if ("cursor" !in it) sessions(session("one"), "\"page two\"") else sessions(session("two", "\"t2\"", true)) }
        mac.answers[bring] = { json("""{"threadId":"t2","imported":true}""") }
        with(open()) {
            browse()
            until("next page") { row("Load more") != null }
            touch("Load more")
            until("two") { row("Review two") != null }
            page.shot("acp-sessions")
            assertEquals(json("""{"projectId":"p","instanceId":"agent","cursor":"page two"}"""), heard(list).last())
            touch("Review two")
            until("finish") { row("Finish importing history") != null }
            assertNull(row("Delete"))
            touch("Finish importing history")
            until("thread") { Nowhere.opened.lastOrNull() == Route.Thread(StandInMac.Id, "t2", "Review two") }
            assertEquals(json("""{"projectId":"p","instanceId":"agent","sessionId":"two","title":"Review two"}"""), heard(bring).single())
        }
    }

    @Test fun `delete requires confirmation and only drops a session after the agent agrees`() {
        mac.config = config()
        mac.answers[list] = { sessions(session("one")) }
        mac.answers[delete] = { json("""{"deleted":false}""") }
        with(open()) {
            browse()
            until("list") { row("Review one") != null }
            touch("Review one")
            until("details") { row("Delete") != null }
            touch("Delete")
            until("first warning") { says("Permanently delete") }
            assertTrue(heard(delete).isEmpty())
            touch("Delete")
            until("refused") { says("confirm the change") && row("Delete") != null }
            mac.answers[delete] = { json("""{"deleted":true}""") }
            touch("Delete")
            until("second warning") { says("Permanently delete") }
            touch("Delete")
            until("gone") { says("has no sessions") }
            assertEquals(2, heard(delete).size)
            assertEquals(json("""{"instanceId":"agent","projectId":"p","sessionId":"one"}"""), heard(delete).last())
        }
    }

    @Test fun `removal asks again after the account changes and only then cleans up its own download`() {
        mac.config = config()
        mac.answers[uninstall] = { json("""{"removed":true,"agentId":"sky"}""") }
        with(open()) {
            openAccount()
            until("settings") { row("Details") != null }
            assertNull("what cannot be undone is one touch away", row("Remove agent"))
            touch("Details")
            until("removal") { row("Remove agent") != null }
            touch("Remove agent")
            until("confirmation") { says("Remove Sky?") }
            mac.config = config("Cloud")
            until("stale confirmation dismissed") { says("Cloud") && !says("Remove Sky?") }
            assertTrue(heard(write).isEmpty())
            touch("Remove agent")
            until("another confirmation") { says("Remove Cloud?") }
            touch("Remove agent")
            until("uninstalled") { heard(uninstall).isNotEmpty() && Nowhere.raised == null }
            assertEquals(json("""{"agentId":"sky"}"""), heard(uninstall).single())
            assertEquals(json("""{"instanceId":"agent","operation":"remove"}"""), heard(write).single()["providerInstanceMutation"])
        }
    }

    @Test fun `turning a local agent off preserves all its settings and leaves its files alone`() {
        mac.config = config(source = "local")
        with(open()) {
            openAccount()
            until("switch") { row("Active") != null }
            touch("Active")
            until("saved") { heard(write).isNotEmpty() && Nowhere.raised == null }
            val change = heard(write).single()["providerInstanceMutation"].obj()!!
            assertEquals("upsert", change["operation"].str())
            assertEquals(json("""{"driver":"acpRegistry","displayName":"Sky","enabled":false,"config":{"source":"local","agentId":"sky","keep":"this"}}"""), change["instance"])
            assertTrue(heard(uninstall).isEmpty())
        }
    }

    @Test fun `a sign-in page opens only after consent and acceptance, and the URL stays out of the sheet`() {
        val accept = "server.acceptAcpRegistryUrlAuth"
        mac.config = config(setup = ""","setup":{"canAuthenticate":false},"auth":{"action":{"elicitationId":"ask","message":"The computer needs permission","url":"https://login.example/start?token=hidden-value"}}""")
        mac.answers[accept] = { json("""{"accepted":false}""") }
        with(open()) {
            openAccount()
            val label = "Open the sign-in page"
            until("sign-in choice") { row(label) != null }
            touch(label)
            until("destination") { says("login.example") }
            assertFalse(says("hidden-value"))
            assertTrue(heard(accept).isEmpty())
            touch(label)
            until("expired") { says("sign-in ran out") }
            assertEquals(json("""{"instanceId":"agent","elicitationId":"ask"}"""), heard(accept).single())
            assertTrue(heard(watch).isEmpty())
        }
    }

    @Test fun `an agent signed in outside T3 can sign out without a provider auth stream`() {
        val logout = "server.logoutAcpRegistry"
        mac.config = config(setup = ""","setup":{"canAuthenticate":false},"auth":{"status":"authenticated","canLogout":true}""")
        mac.answers[logout] = { json("""{"loggedOut":true}""") }
        with(open()) {
            openAccount()
            until("sign out") { row("Sign out") != null }
            touch("Sign out")
            until("consent") { says("Sign out of Sky?") }
            assertTrue(heard(logout).isEmpty())
            touch("Sign out")
            until("signed out") { heard(logout).isNotEmpty() && row("Sign out") == null }
            assertEquals(json("""{"instanceId":"agent"}"""), heard(logout).single())
            assertTrue(heard(watch).isEmpty())
            assertTrue(heard("provider.auth.logout").isEmpty())
        }
    }

    @Test fun `removing one of two accounts never uninstalls their shared program`() {
        mac.config = config(extra = ""","another":{"driver":"acpRegistry","config":{"agentId":"sky"}}""")
        with(open()) {
            openAccount()
            until("settings") { row("Details") != null }
            assertNull("what cannot be undone is one touch away", row("Remove agent"))
            touch("Details")
            until("removal") { row("Remove agent") != null }
            touch("Remove agent")
            until("consent") { says("Remove Sky?") }
            touch("Remove agent")
            until("removed") { heard(write).isNotEmpty() && Nowhere.raised == null }
            assertTrue(heard(uninstall).isEmpty())
        }
    }
}
