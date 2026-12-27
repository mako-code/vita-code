package dev.mako.vita.code.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import dev.mako.vita.code.PicturesOnRequest
import dev.mako.vita.code.data.CrashLog
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.obj
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

private const val Typed = "hunter2-typed-secret"

/** A page of the tools with a computer behind it that answers. */
internal class ToolStage(path: String?, val tool: ToolMac, dark: Boolean = true, font: Float = 1f, more: Graph.() -> Unit = {}, environmentId: String? = StandInMac.Id, waitForScopes: Boolean = true, before: EnvironmentConnection.() -> Unit = {}) {
    /** The page is left when this is false. */
    var shown by mutableStateOf(true)
    val page = StrandPage(dark, font, prepare = { follows(tool.mac, waitForScopes = waitForScopes).before(); more() }) { if (shown) SettingsScreen(Route.Settings(if (path == null) SettingsPages.Tools else if (path.startsWith("/")) path.drop(1) else "${SettingsPages.Tools}/$path", environmentId)) }

    init {
        Nowhere.opened.clear(); Nowhere.said.clear(); Nowhere.backs = 0
        try {
            page.ready(); page.turn(30)
        } catch (error: Throwable) {
            runCatching { page.end() }.exceptionOrNull()?.let(error::addSuppressed)
            throw error
        }
    }

    fun nodes(): List<SemanticsNode> = page.semantics.semanticsOwner.getAllSemanticsNodes(true).filter { it.layoutInfo.isPlaced }
    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    fun says(words: String) = nodes().any { node -> node.texts().any { words in it } }
    fun row(name: String) = nodes().lastOrNull { (it.texts().firstOrNull() == name || name in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()) && it.config.getOrNull(SemanticsActions.OnClick) != null }
    fun state(name: String) = row(name)?.config?.getOrNull(SemanticsProperties.StateDescription)
    fun touch(name: String) {
        checkNotNull(row(name)) { "$name is not there: ${nodes().flatMap { it.texts() }}" }.config[SemanticsActions.OnClick].action!!()
        page.turn(50)
    }
    fun field(label: String) = nodes().firstOrNull { label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() && it.config.getOrNull(SemanticsActions.SetText) != null }
    fun type(label: String, text: String) {
        checkNotNull(field(label)) { "no field $label" }.config[SemanticsActions.SetText].action!!(AnnotatedString(text))
        page.turn(20)
    }
    fun until(what: String, met: () -> Boolean) {
        // Never fewer than 300 frames, and on a busy machine as many as fit into some real seconds.
        val end = System.nanoTime() + 5_000_000_000L
        var tries = 0
        while (tries++ < 150 || System.nanoTime() < end) { if (met()) return; page.turn(2); Thread.sleep(5) }
        error("Never: $what. It says ${nodes().flatMap { it.texts() }}")
    }
    fun heard(method: String) = tool.mac.asked(method)
    fun end() = page.end()
}

/** Adding and changing an MCP server, as somebody does it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToolPageTest {
    private val tool = ToolMac(ToolMac.Some)
    private lateinit var stage: ToolStage

    @After fun end() {
        if (::stage.isInitialized) stage.end()
        tool.close()
    }

    private fun open(path: String?, tool: ToolMac = this.tool) = ToolStage(path, tool).also { stage = it }

    @Test fun `the server list uses its inline icons and leaves external addresses alone`() {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"><circle cx="12" cy="12" r="11" fill="#6ba6de"/><path stroke="white" stroke-width="2" d="M7 12l4 4 6-8"/></svg>"""
        val icon = "data:image/svg+xml;base64," + java.util.Base64.getEncoder().encodeToString(svg.toByteArray())
        val first = json("""{"name":"tickets","signIn":"signed-in","icon":"$icon"}""")
        val second = json("""{"name":"database","signIn":"signed-in","icon":"https://example.test/a.png"}""")
        assertEquals(icon, ToolServer.of(first).icon)
        assertNull(ToolServer.of(second).icon)
        tool.mac.answers["mcpGateway.servers"] = { json("""{"servers":[$first,$second]}""") }
        with(open(null)) {
            until("both servers") { row("tickets") != null && row("database") != null }
            assertTrue(heard("mcpGateway.serverIcons").isEmpty())
            page.shot("tool-logos")
            touch("tickets")
            until("menu available") { page.menu != null }
        }
    }

    @Test fun `a failed server list explains how to retry each section separately`() {
        val own = "mcpGateway.servers"
        val fromAgents = "tools.agentMcpServers"
        val mine = tool.mac.answers.getValue(own)
        val agents = tool.mac.answers.getValue(fromAgents)
        tool.mac.answers[own] = { throw Refusal("UnknownMethod", "No $own") }
        tool.mac.answers[fromAgents] = { throw Refusal("UnknownMethod", "No $fromAgents") }
        with(open(null)) {
            val check = "Couldn’t check the MCP servers"
            val read = "Couldn’t read your agents’ settings"
            until("two retry controls") { row(check) != null && row(read) != null }
            assertFalse(says(own) || says(fromAgents))
            assertEquals("Try again", state(check))
            assertEquals("Try again", state(read))
            tool.mac.answers[own] = mine
            tool.mac.answers[fromAgents] = agents
            touch(check)
            until("servers") { !says(check) && says("database") }
            assertTrue(says(read))
            touch(read)
            until("no agent servers") { !says(read) && says("No agent has one in its own settings.") }
            assertEquals(2, heard(own).size)
            assertEquals(2, heard(fromAgents).size)
        }
    }

    @Test fun `it asks only what the chosen kind needs`() = with(open("new")) {
        assertTrue(field("Command") != null && row("Add an argument") != null && field("Address") == null && row("Own OAuth client") == null)
        assertTrue(says("Environment variables") && says("A program that starts on ${StandInMac.Label}."))
        touch("Address")
        assertTrue(field("Address") != null && field("Command") == null && row("Add an argument") == null)
        assertTrue(says("Headers") && field("Client ID") == null)
        touch("Own OAuth client")
        assertTrue(listOf("Client ID", "Client secret, if it has one", "Issuer", "Token endpoint").all { field(it) != null })
    }

    @Test fun `it says what is wrong while somebody types, and what is missing only when it is to be saved`() = with(open("new")) {
        assertFalse(says("Give it a name."))
        type("Name", "My Server")
        assertTrue(says("Lowercase letters, digits"))
        type("Name", "tickets")
        assertTrue(says("${StandInMac.Label} already has a server with this name."))
        type("Name", "files")
        until("nothing is wrong any more") { !says("already has a server") && !says("Lowercase letters") }
        touch("Add server")
        assertTrue(says("Enter the program to start, such as npx."))
        type("Command", "npx")
        until("that is fine too") { !says("Enter the program") }
        type("Name", "")
        assertTrue(says("Give it a name."))
        assertEquals("nothing was sent", 0, heard("server.updateSettings").size)
    }

    @Test fun `a server is added with a secret, which is then nowhere on the phone`() = with(open("new")) {
        ShadowLog.clear()
        touch("Address")
        type("Name", "wiki")
        type("Address", "https://wiki.example.com/mcp")
        touch("Add a header")
        val names = nodes().filter { "Name" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
        names.last().config[SemanticsActions.SetText].action!!(AnnotatedString("Authorization"))
        page.turn(10)
        // A copied key often brings the end of its line along.
        type("Value", "$Typed\n")
        assertFalse("covered on the screen", says(Typed) || nodes().any { it.config.getOrNull(SemanticsProperties.EditableText)?.text?.contains(Typed) == true })
        assertFalse("not in what Android keeps of the page", Typed in String(page.saved(), Charsets.UTF_16LE) || Typed in String(page.saved(), Charsets.ISO_8859_1))
        touch("Add server")
        until("saved") { heard("server.updateSettings").isNotEmpty() && Nowhere.backs == 1 }
        assertEquals(json("""{"patch":{"mcpServers":{"wiki":{"enabled":true,"transport":{"type":"http","url":"https://wiki.example.com/mcp","headers":[{"name":"Authorization","value":"$Typed","sensitive":true}]}}}}}"""), heard("server.updateSettings").single())
        assertNull("nothing is asked on the way out", Nowhere.raised)
        assertEquals(StandInMac.Id to "wiki", SettingsScope.of(page.graph).addedTool)
        val files = RuntimeEnvironment.getApplication().dataDir.walk().filter { it.isFile }.toList()
        assertEquals("no file has it", emptyList<File>(), files.filter { Typed in String(it.readBytes(), Charsets.ISO_8859_1) })
        assertEquals("no log has it", emptyList<String>(), ShadowLog.getLogs().map { "${it.msg} ${it.throwable}" }.filter { Typed in it })
    }

    @Test fun `a refusal keeps the form, in the computer's words, and out of the crash reports`() = with(open("new")) {
        tool.refuses = "Your organization allows no servers."
        type("Name", "files"); type("Command", "npx")
        touch("Add a variable")
        nodes().filter { "Name" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }.last().config[SemanticsActions.SetText].action!!(AnnotatedString("KEY"))
        page.turn(10)
        type("Value", Typed)
        touch("Add server")
        until("the words") { says("Your organization allows no servers.") }
        assertEquals(0, Nowhere.backs)
        assertNotNull("it can be tried again", row("Add server"))
        assertTrue(CrashLog.read(RuntimeEnvironment.getApplication()).none { Typed in "$it" })
    }

    @Test fun `leaving asks once something was changed, and only then`() = with(open("new")) {
        touch("Add a variable")
        page.back()
        assertEquals("a line left empty is no change", 1 to null, Nowhere.backs to Nowhere.raised)
        type("Command", "npx")
        page.back()
        assertEquals(1, Nowhere.backs)
        assertTrue(says("Discard your changes?"))
        touch("Discard")
        assertEquals(2, Nowhere.backs)
    }

    @Test fun `a saved secret is said to be there and never shown`() = with(open("edit/database")) {
        assertNull("its name stands on top and stays", field("Name"))
        assertTrue(state("DB_TOKEN").orEmpty().startsWith("Saved") && state("DB_HOST").orEmpty().startsWith("localhost"))
        touch("DB_TOKEN")
        assertNotNull(field("Saved. Type to replace it"))
        assertTrue(says("To turn this off, type the value again.") && row("Secret")?.config?.contains(SemanticsProperties.Disabled) == true)
        type("Command", "bunx")
        touch("Save")
        until("saved") { Nowhere.backs == 1 }
        val env = heard("server.updateSettings").single()["patch"].obj()!!["mcpServers"].obj()!!["database"].obj()!!["transport"].obj()!!["env"]
        assertEquals("""[{"name":"DB_TOKEN","value":"","sensitive":true,"valueRedacted":true},{"name":"DB_HOST","value":"localhost","sensitive":false}]""", env.toString())
    }

    @Test fun `one that was removed elsewhere says so and is not brought back`() = with(open("edit/notes")) {
        type("Address", "https://new.example.com")
        tool.put(JsonObject(tool.tools - "notes"))
        until("it says so") { says("This server was removed somewhere else.") }
        assertTrue(row("Save")?.config?.contains(SemanticsProperties.Disabled) != false)
        assertEquals("what was typed is still there", "https://new.example.com", field("Address")?.config?.getOrNull(SemanticsProperties.EditableText)?.text)
    }

    @Test fun `one an agent has is taken over with what is missing open`() {
        val found = """{"name":"My DB","transport":{"type":"stdio","command":"db","args":["--ro"],"env":[{"name":"TOKEN","value":"","sensitive":true}]},"valuesToEnter":["TOKEN"],"dropped":["cwd"],"sources":[{"agent":"Claude","driver":"claudeAgent","file":"~/.claude.json","disabled":true}]}"""
        tool.mac.answers["tools.agentMcpServers"] = { json("""{"servers":[$found]}""") }
        val list = open(null)
        list.until("the found one") { list.row("My DB") != null }
        list.touch("My DB")
        val route = Nowhere.opened.single() as Route.Settings
        assertEquals("${SettingsPages.Tools}/found/${AgentTool(json(found)).key}" to StandInMac.Id, route.page to route.environmentId)
        list.end()
        with(open(route.page!!.substringAfter('/'))) {
            until("the form") { field("Name")?.config?.getOrNull(SemanticsProperties.EditableText)?.text == "my-db" }
            assertTrue(says("T3 Code doesn’t keep these settings: cwd.") && row("Address") == null)
            type("Value", "v")
            touch("Add server")
            until("saved") { Nowhere.backs == 1 }
            assertEquals(json("""{"patch":{"mcpServers":{"my-db":{"enabled":false,"transport":{"type":"stdio","command":"db","args":["--ro"],"env":[{"name":"TOKEN","value":"v","sensitive":true}]}}}}}"""), heard("server.updateSettings").single())
        }
    }

    @Test fun `what was just added asks for its sign-in`() {
        tool.signIns = mapOf("tickets" to "signed-out")
        with(open(null)) {
            assertNull(Nowhere.raised)
            SettingsScope.of(page.graph).addedTool = StandInMac.Id to "tickets"
            until("the sign-in") { says("Sign in to tickets") }
            assertNull(SettingsScope.of(page.graph).addedTool)
        }
    }

    @Test fun `who may not change servers is offered nothing to add`() {
        tool.mac.scopes = Scope.entries.map { it.wire } - Scope.SettingsWrite.wire
        with(open(null)) {
            until("the list") { says("tickets") }
            assertNull(row("Add a server"))
        }
    }

    private fun ToolStage.act(name: String) = checkNotNull(page.menu).groups.flatten().filterIsInstance<Act>().first { it.name == name }

    @Test fun `the menu of a server changes it, turns it off, and removes it with a question`() = with(open(null)) {
        until("the list") { row("tickets") != null }
        touch("tickets")
        act("Edit").run()
        assertEquals("${SettingsPages.Tools}/edit/tickets", (Nowhere.opened.single() as Route.Settings).page)
        val before = tool.tools["tickets"].obj()!!
        act("Turn off").run()
        until("it is off") { heard("server.updateSettings").size == 1 }
        val off = JsonObject(before + ("enabled" to JsonPrimitive(false)))
        assertEquals("all of it goes back, with the marks of its secrets", json("""{"patch":{"mcpServers":{"tickets":$off}}}"""), heard("server.updateSettings").single())
        val remove = checkNotNull(page.menu).groups.flatten().filterIsInstance<Ask>().single()
        assertEquals("Remove tickets?", remove.question)
        remove.run()
        until("it is gone") { "tickets" !in tool.tools }
        assertEquals(json("""{"server":"tickets","removingFrom":null}"""), heard("mcpGateway.signOut").single())
        assertEquals(json("""{"patch":{"mcpServers":{"tickets":null}}}"""), heard("server.updateSettings").last())
    }

    @Test fun `servers that did not start say in which agent, with what helps`() {
        tool.mac.config = JsonObject(tool.mac.config + json("""{"providers":[${StandInMac.provider("claude", "claudeAgent", "Claude", """"mcpStartupFailures":[
            {"name":"tickets","definedBy":"settings","canDisable":false,"projectId":null},{"name":"own","definedBy":"agent","canDisable":true,"projectId":null},{"name":"mail","definedBy":"agent","canDisable":false,"projectId":null,"signIn":{"threadId":"t1","providerThreadId":"x"}}]""")}]}"""))
        with(open(null)) {
            until("them") { says("Needs attention") }
            assertTrue(says("Didn’t start in Claude") && says("Claude needs a sign-in"))
            touch("own")
            act("Turn off").run()
            until("it was sent") { heard("server.updateSettings").isNotEmpty() }
            assertEquals(json("""{"patch":{"setAgentMcpServerOff":{"name":"own","off":true}}}"""), heard("server.updateSettings").single())
            touch("mail")
            act("Open the thread").run()
            assertEquals(Route.Thread(StandInMac.Id, "t1"), Nowhere.opened.single())
        }
    }
}

/** Beside the list of settings another row takes the place of a form, which is as good as leaving it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h1600dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WideToolTest {
    @Test fun `it asks there as well`() {
        val tool = ToolMac(ToolMac.Some)
        val page = StrandPage(prepare = { follows(tool.mac); prefs[LastPage] = SettingsPages.Tools }) { SettingsScreen(Route.Settings(null, null)) }
        Nowhere.opened.clear(); Nowhere.backs = 0
        page.ready(); page.turn(60)
        fun nodes() = page.semantics.semanticsOwner.getAllSemanticsNodes(true).filter { it.layoutInfo.isPlaced }
        fun row(name: String) = nodes().lastOrNull { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().firstOrNull()?.text == name && node.config.getOrNull(SemanticsActions.OnClick) != null }
        fun touch(name: String) { checkNotNull(row(name)) { "$name: ${nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }}" }.config[SemanticsActions.OnClick].action!!(); page.turn(60) }
        fun command() = nodes().firstOrNull { "Command" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() && it.config.getOrNull(SemanticsActions.SetText) != null }
        touch("Add a server")
        command()!!.config[SemanticsActions.SetText].action!!(AnnotatedString("npx"))
        page.turn(20)
        touch("Notifications")
        assertNotNull("the form is still there", command())
        assertNotNull("and asks", Nowhere.raised)
        touch("Discard")
        assertNull(command())
        page.end()
        tool.close()
    }
}

/** The pages of the tools, to look at when VITA_PICTURES names a folder. */
@RunWith(PicturesOnRequest::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToolPictures {
    private val found = """{"servers":[{"name":"Browser","transport":{"type":"stdio","command":"npx","args":["browser-mcp"],"env":[]},"valuesToEnter":[],"dropped":[],"sources":[{"agent":"Codex","driver":"codex","file":"~/.codex/config.toml"}]}]}"""

    private fun shot(name: String, path: String?, dark: Boolean = true, font: Float = 1f, servers: String = ToolMac.Some, act: ToolStage.() -> Unit = {}) {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        val tool = ToolMac(servers, """{"mcpGatewayEnabled":false}""")
        tool.signIns = mapOf("tickets" to "signed-in")
        tool.mac.config = JsonObject(tool.mac.config + json("""{"providers":[${StandInMac.provider("claude", "claudeAgent", "Claude", """"mcpStartupFailures":[{"name":"database","definedBy":"settings","canDisable":false,"projectId":null}]""")}],"environment":{"capabilities":{"deleteOldToolCalls":true,"fastWorktreeCheckout":true,"threadGroups":true}}}"""))
        tool.mac.answers["tools.agentMcpServers"] = { json(found) }
        val stage = ToolStage(path, tool, dark, font)
        stage.page.ready()
        stage.act()
        stage.page.turn(60)
        stage.page.shot("mcp-$name")
        stage.end(); tool.close()
    }

    @Test fun lists() { shot("list", null); shot("list-light", null, dark = false); shot("list-none", null, servers = "{}"); shot("labs", "/${SettingsPages.Labs}"); shot("labs-steps", "/${Spot.OldSteps.link}") }
    @Test fun forms() { shot("new", "new"); shot("new-filled", "new") { type("Name", "files"); type("Command", "npx"); touch("Add an argument"); type("Argument 1", "-y"); touch("Add an argument"); type("Argument 2", "file-server"); touch("Add a variable") } }
    @Test fun addresses() { shot("address", "new") { touch("Address") }; shot("address-light", "edit/tickets", dark = false) { touch("Authorization") } }
    @Test fun wrong() { shot("wrong", "new") { type("Name", "My Server"); touch("Add a variable"); touch("Add server") } }
    @Test fun edits() { shot("edit", "edit/database"); shot("edit-light", "edit/database", dark = false) { touch("DB_TOKEN") } }
    @Test fun large() { shot("large", "edit/database", font = 2f); shot("large-light", "edit/tickets", dark = false, font = 2f); shot("list-large", null, font = 2f) }
    @Test @Config(sdk = [35], qualifiers = "de-w360dp-h800dp-420dpi") fun german() { shot("de", "new"); shot("de-list", null, dark = false); shot("de-edit", "edit/tickets"); shot("de-labs", "/${Spot.OldSteps.link}") }
    @Test @Config(sdk = [35], qualifiers = "de-w360dp-h800dp-420dpi") fun germanLarge() { shot("de-large", "edit/tickets", dark = false, font = 2f) }
}
