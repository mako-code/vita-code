package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.AuthAccess
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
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

/** Setting something up from the phone, with a computer behind it that answers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h2600dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SetupPagesTest {
    private val tool = ToolMac(ToolMac.Some)
    private val mac get() = tool.mac
    private var other: StandInMac? = null
    private lateinit var stage: ToolStage
    private val save = "server.updateSettings"

    private fun open(path: String?, font: Float = 1f) = ToolStage(path, tool, font = font, more = { other?.let { follows(it, "Laptop", append = true) } }).also { stage = it }
    private fun ToolStage.typed(label: String) = field(label)?.config?.getOrNull(SemanticsProperties.EditableText)?.text

    @After fun end() {
        if (::stage.isInitialized) stage.end()
        other?.close()
        tool.close()
    }

    @Test fun `a new server is saved, tested and corrected without leaving the form or typing anything twice`() {
        tool.signIns = mapOf("wiki" to "unreachable")
        with(open("new")) {
            touch("Address")
            type("Name", "wiki")
            type("Address", "https://wiki.example.com/mpc")
            touch("Save and test")
            until("why it failed") { says("couldn’t be reached") }
            assertEquals("still in the form", 0, Nowhere.backs)
            assertEquals("https://wiki.example.com/mpc", typed("Address"))
            assertEquals(1, heard(save).size)
            tool.signIns = mapOf("wiki" to "no-sign-in")
            type("Address", "https://wiki.example.com/mcp")
            until("an answer about another address is gone") { !says("couldn’t be reached") }
            touch("Save and test")
            until("it answers") { says("Connected.") }
            assertEquals("the same server was changed, no second one added", setOf("wiki"), heard(save).flatMap { it["patch"].obj()!!["mcpServers"].obj()!!.keys }.toSet())
            assertEquals("https://wiki.example.com/mcp", tool.tools["wiki"].obj()!!["transport"].obj()!!["url"].str())
            touch("Test connection")
            until("asked again") { heard("mcpGateway.servers").size >= 3 }
            assertEquals("a test of what is saved saves nothing", 2, heard(save).size)
            page.back()
            assertEquals("nothing would be lost, so nothing is asked", 1 to null, Nowhere.backs to Nowhere.raised)
        }
    }

    @Test fun `blocked, installed and available servers stand apart, each blocked one with its computer and what helps`() {
        tool.signIns = mapOf("tickets" to "unreachable")
        val known = """{"name":"database","transport":${tool.tools["database"].obj()!!["transport"]},"sources":[{"agent":"Claude","driver":"claudeAgent","file":"a"}]}"""
        val fresh = """{"name":"files","transport":{"type":"stdio","command":"files","args":[],"env":[]},"sources":[{"agent":"Claude","driver":"claudeAgent","file":"a"}]}"""
        mac.answers["tools.agentMcpServers"] = { json("""{"servers":[$known,$fresh]}""") }
        with(open(null)) {
            until("the groups") { says("Needs attention · ${StandInMac.Label}") && says("Installed · ${StandInMac.Label}") && row("files") != null }
            assertTrue(says("Available from your agents · ${StandInMac.Label}"))
            assertEquals("Check again", state("tickets"))
            assertTrue(says("${StandInMac.Label} · Couldn’t be reached"))
            assertEquals("what is installed is not offered once more", 1, nodes().count { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().firstOrNull()?.text == "database" })
        }
    }

    @Test fun `a service is tested before it is saved, and its words stay out of sight`() {
        val list = "server.listTextGeneratorModels"
        mac.config = json("""{"settings":{"usageLimitSources":{},"textGenerators":{}},"environment":{"capabilities":{"textGeneratorUpdates":true}},"providers":[]}""")
        mac.answers[list] = { throw Refusal("Error", "401 for private-key at 10.0.0.3") }
        with(open("/${SettingsPages.Providers}")) {
            until("the entry") { row("Add a text generator") != null }
            touch("Add a text generator")
            touch("OpenRouter")
            type("API key (optional)", "typed-key")
            touch("Test connection")
            assertTrue("a key is sent only after a yes", heard(list).isEmpty() && says("Connect to openrouter.ai?"))
            touch("Test connection")
            until("the reason") { says("${StandInMac.Label} · The key was refused.") }
            assertFalse(says("private-key") || says("10.0.0.3"))
            assertTrue(heard(save).isEmpty())
            assertNotNull("the form is as it was", field("API key (optional)"))
            mac.answers[list] = { json("""{"models":[{"id":"a","name":"A"},{"id":"b","name":"B"}]}""") }
            touch("Test connection"); touch("Test connection")
            until("what it found") { says("${StandInMac.Label} · 2 models available") && !says("The key was refused.") }
            assertTrue(heard(save).isEmpty())
        }
    }

    @Test fun `an agent shows its first missing step, and a test asks the computer again`() {
        fun config(auth: String, models: String) = json("""{"settings":{"providerInstances":{"agent":{"driver":"acpRegistry","displayName":"Sky","enabled":true,"config":{"source":"registry","agentId":"sky"}}}},
            "providers":[{"driver":"acpRegistry","instanceId":"agent","displayName":"Sky","installed":true,"enabled":true,"auth":{"status":"$auth"},"models":[$models]}]}""")
        mac.config = config("unauthenticated", "")
        mac.answers["server.refreshProviders"] = { mac.config = config("authenticated", """{"slug":"m","name":"M"}"""); json("{}") }
        with(open("/${SettingsPages.Providers}")) {
            until("the agent with its next step") { says("Sign in to its account on ${StandInMac.Label}.") }
            nodes().first { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text == "Sky" && it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick) != null }.config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action!!()
            until("the steps") { says("Setup") && says("Signed in") && row("Test connection") != null }
            assertNull(row("Remove agent"))
            touch("Test connection")
            until("all of it is done") { says("Ready to use") && says("1 model available") }
            assertEquals(json("""{"refreshModels":true,"reloadSecrets":true}"""), heard("server.refreshProviders").single())
        }
    }

    @Test fun `a failed update stays on the page with its computer, and goes when the version is there`() {
        val update = "server.updateProvider"
        fun config(version: String) = json("""{"settings":{},"providers":[{"instanceId":"codex","driver":"codex","displayName":"Codex","installed":true,"version":"$version",
            "versionAdvisory":{"status":"${if (version == "1") "behind_latest" else "current"}","latestVersion":"2","canUpdate":true}}]}""")
        mac.config = config("1")
        mac.answers[update] = { json("""{"providers":[{"instanceId":"codex","updateState":{"status":"failed"}}]}""") }
        with(open("/${SettingsPages.Providers}")) {
            until("the update") { row("Update all agents") != null }
            touch("Update all agents")
            until("both versions") { state("Codex") == "1 → 2" || nodes().any { it.config.getOrNull(SemanticsProperties.StateDescription) == "1 → 2" } }
            touch("Start updates")
            until("the end") { row("Done") != null && row("Try failed updates again") != null }
            touch("Done")
            until("it is still told") { says("Codex on ${StandInMac.Label} wasn’t updated") }
            mac.config = config("2")
            until("it got there by another way") { !says("wasn’t updated") }
        }
    }

    @Test fun `signing out a device says which one, where, and what stays`() {
        fun session(id: String, label: String, current: Boolean = false) = """{"sessionId":"$id","current":$current,"connected":true,"client":{"label":"$label","os":"Android"},
            "proofKeyThumbprint":"$id","issuedAt":"2026-03-19T13:00:00.000Z","expiresAt":"2099-03-19T13:00:00.000Z","scopes":["orchestration:read"]}"""
        mac.answers[AuthAccess.Stream] = { json("""{"version":1,"type":"snapshot","revision":2,"payload":{"clientSessions":[${session("a", "Pixel", true)},${session("b", "Tablet")},${session("c", "Desk")}],"pairingLinks":[],"connectDevices":[]}}""") }
        with(open("/${SettingsPages.Access}")) {
            until("the devices") { row("Tablet") != null }
            touch("Tablet"); touch("Sign out")
            assertTrue(says("Affected: Tablet") && says("Only on: ${StandInMac.Label}"))
            assertTrue(says("This device and 1 other stay connected to ${StandInMac.Label}."))
            touch("Cancel")
            touch("Sign out other devices")
            assertTrue(says("Affected: Tablet and Desk") || says("Affected: Desk and Tablet"))
            assertTrue(says("This device stays connected to ${StandInMac.Label}."))
        }
    }

    @Test fun `beside Save stand the next two runs, and a model the computer no longer has`() {
        mac.streams += "scheduledTasks.subscribe"
        fun tasks(model: String) = json("""{"timeZone":"Asia/Tokyo","tasks":[{"id":"t","title":"Tidy up","prompt":"Go","enabled":true,"projectId":"p","threadMode":"new_thread","runtimeMode":"full-access",
            "modelSelection":{"instanceId":"codex","model":"$model"},"workspaceStrategy":{"type":"root"},"schedule":{"type":"fixed_time","timeOfDay":"09:00"}}]}""")
        mac.answers["scheduledTasks.subscribe"] = { tasks("gone-model") }
        with(open("/${SettingsPages.Tasks}/edit/t")) {
            until("the runs") { says("Next runs") }
            val said = nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } }.first { it.startsWith("Next runs") }
            assertEquals("a line for each of the two", 3, said.lines().size)
            assertTrue(said, said.lines().drop(1).all { "on ${StandInMac.Label}" in it })
            assertTrue(says("This model isn’t available on ${StandInMac.Label}."))
            touch("Active")
            until("a task that is off has none") { says("Turned off, so it won’t run.") && !says("Next runs") }
        }
    }

    @Test fun `what the search finds says which computers it changes`() {
        val laptop = StandInMac(id = "laptop", label = "Laptop").also { other = it }
        laptop.config = JsonObject(mac.config)
        with(open("/${SettingsPages.Agents}")) {
            val scope = SettingsScope.of(page.graph)
            until("both computers") { scope.state.value.available.size == 2 }
            val state = scope.state.value.copy(selectedIds = setOf("laptop"))
            assertEquals("one choice for many pages", listOf("Laptop"), Spot.Permissions.reach(state)!!.selected.map { it.label })
            assertEquals("pages about each computer ignore it", 2, Entry.Accounts.reach(state)!!.selected.size)
            assertNull("what this phone keeps changes none", Spot.ChatBubbles.reach(state))
            assertNull(Entry.Appearance.reach(state))
        }
    }

    @Test fun `with several computers the page keeps what it applies to in its bar`() {
        val laptop = StandInMac(id = "laptop", label = "Laptop").also { other = it }
        laptop.config = JsonObject(mac.config)
        with(open("/${SettingsPages.Agents}")) {
            until("both") { says("Agents · Both computers") }
            SettingsScope.of(page.graph).toggle("laptop")
            until("only one") { says("Agents · ${StandInMac.Label}") }
            assertTrue("permissions stand apart from how agents work", says("Permissions") && says("How agents work"))
        }
    }
}
