package dev.mako.vita.code.settings

import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.testing.SoftKeyStore
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.obj
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Every request about MCP servers, word for word, as a computer hears it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ToolSavingTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var played: ToolMac? = null
    private lateinit var host: EnvironmentConnection

    @Before fun begin() = SoftKeyStore.install()

    @After fun end() {
        scope.cancel()
        played?.close()
    }

    private fun mac(servers: String = ToolMac.Some, knowsClients: Boolean = true) = ToolMac(servers, knowsClients = knowsClients).also {
        played = it
        it.secrets += mapOf("database/DB_TOKEN" to "old-token", "tickets/Authorization" to "Bearer old", "tickets/oauth" to "old-client")
        host = Graph(RuntimeEnvironment.getApplication(), scope).follows(it.mac)
    }

    /** The requests that change something, in order. */
    private fun ToolMac.heard() = mac.calls.filter { it.method in setOf("server.updateSettings", "mcpGateway.signOut") }.map { it.method to it.payload }
    private fun opened(name: String) = host.config.value!!.settings["mcpServers"].obj()!![name].obj()!!
    private fun draft(name: String) = ToolDraft.of(name, opened(name)["transport"].obj()!!)
    private fun save(draft: ToolDraft, opened: JsonObject? = null, on: Boolean = true) = runBlocking { withTimeout(20_000) { saveTool(host, draft, opened, on) } }

    @Test fun `a new command`() {
        val mac = mac()
        val draft = ToolDraft("files", command = " npx ", args = listOf("-y", "file server", "--root=/a b"), variables = listOf(ToolVariable(1, "KEY", " se cret "), ToolVariable(2, "MODE", "fast", secret = false), ToolVariable(3, "EMPTY", "", secret = false), ToolVariable(4)))
        assertEquals(ToolSaved.Done, save(draft))
        assertEquals(
            listOf("server.updateSettings" to json("""{"patch":{"mcpServers":{"files":{"enabled":true,"transport":{"type":"stdio","command":"npx","args":["-y","file server","--root=/a b"],
            "env":[{"name":"KEY","value":" se cret ","sensitive":true},{"name":"MODE","value":"fast","sensitive":false},{"name":"EMPTY","value":"","sensitive":false}]}}}}}""")),
            mac.heard(),
        )
        assertEquals(" se cret ", mac.secrets["files/KEY"])
    }

    @Test fun `a new address, with and without a client of one's own`() {
        val mac = mac()
        val plain = ToolDraft("wiki", true, address = " https://wiki.example.com/mcp ", variables = listOf(ToolVariable(1, "X-Team", "\${TEAM}", secret = false)), command = "left over", client = ToolClient(id = "typed, then turned off"))
        save(plain)
        save(plain.copy(name = "mail", variables = emptyList(), client = ToolClient(true, " me ", "client-secret", issuer = "https://id.example.com", tokens = "https://id.example.com/token")))
        save(plain.copy(name = "bare", variables = emptyList(), client = ToolClient(true, "me")), on = false)
        assertEquals(
            listOf(
                json("""{"patch":{"mcpServers":{"wiki":{"enabled":true,"transport":{"type":"http","url":"https://wiki.example.com/mcp","headers":[{"name":"X-Team","value":"${'$'}{TEAM}","sensitive":false}]}}}}}"""),
                json("""{"patch":{"mcpServers":{"mail":{"enabled":true,"transport":{"type":"http","url":"https://wiki.example.com/mcp","headers":[],"oauth":{"clientId":"me","issuer":"https://id.example.com","tokenEndpoint":"https://id.example.com/token","clientSecret":{"value":"client-secret","sensitive":true}}}}}}}"""),
                json("""{"patch":{"mcpServers":{"bare":{"enabled":false,"transport":{"type":"http","url":"https://wiki.example.com/mcp","headers":[],"oauth":{"clientId":"me"}}}}}}"""),
            ),
            mac.heard().map { it.second },
        )
    }

    @Test fun `saving something else leaves every secret where it is`() {
        val mac = mac()
        val before = HashMap(mac.secrets)
        assertEquals(ToolSaved.Done, save(draft("database").copy(command = "bunx"), opened("database")))
        val tickets = draft("tickets")
        assertEquals(ToolSaved.Done, save(tickets.copy(client = tickets.client.copy(id = "tablet")), opened("tickets")))
        assertEquals(
            listOf(
                "server.updateSettings" to json("""{"patch":{"mcpServers":{"database":{"enabled":true,"transport":{"type":"stdio","command":"bunx","args":["-y","db-server","--read only"],
                "env":[{"name":"DB_TOKEN","value":"","sensitive":true,"valueRedacted":true},{"name":"DB_HOST","value":"localhost","sensitive":false}]}}}}}"""),
                "server.updateSettings" to json("""{"patch":{"mcpServers":{"tickets":{"enabled":true,"transport":{"type":"http","url":"https://tickets.example.com/mcp",
                "headers":[{"name":"Authorization","value":"","sensitive":true,"valueRedacted":true}],"oauth":{"clientId":"tablet","issuer":"https://id.example.com","clientSecret":{"value":"","sensitive":true,"valueRedacted":true}}}}}}}"""),
            ),
            mac.heard(),
        )
        assertEquals(before, mac.secrets)
    }

    @Test fun `a secret moves with its new name, and a typed one takes its place`() {
        val mac = mac()
        val draft = draft("database")
        assertTrue("the phone never had it", draft.variables[0].value.isEmpty() && draft.variables[0].keeps)
        save(draft.with(draft.variables[0].copy(name = "DB_KEY")), opened("database"))
        assertEquals(json("""{"name":"DB_KEY","value":"","sensitive":true,"valueRedacted":true,"storedAs":{"server":"database","variable":"DB_TOKEN"}}"""), sent(mac))
        assertEquals("old-token", mac.secrets["database/DB_KEY"])
        until("the new name") { draft("database").variables[0].name == "DB_KEY" }
        save(draft("database").let { it.with(it.variables[0].copy(value = "new-token")) }, opened("database"))
        assertEquals(json("""{"name":"DB_KEY","value":"new-token","sensitive":true}"""), sent(mac))
        assertEquals("new-token", mac.secrets["database/DB_KEY"])
        // Typed and cleared again it is the saved one, whatever the switch said in between.
        until("saved again") { draft("database").variables[0].keeps }
        save(draft("database").let { it.with(it.variables[0].copy(value = "", secret = false)) }, opened("database"))
        assertEquals(json("""{"name":"DB_KEY","value":"","sensitive":true,"valueRedacted":true}"""), sent(mac))
        assertEquals("new-token", mac.secrets["database/DB_KEY"])
    }

    private fun sent(mac: ToolMac) = mac.heard().last().second["patch"].obj()!!["mcpServers"].obj()!!.values.single().obj()!!["transport"].obj()!!["env"].let { it as kotlinx.serialization.json.JsonArray }.first().obj()

    @Test fun `what this app does not know stays, and so do arguments that lines cannot show`() {
        val mac = mac("""{"odd":{"enabled":false,"note":1,"transport":{"type":"stdio","command":"run","args":["","two\nlines"],"env":[],"timeout":5}}}""")
        save(draft("odd").copy(command = "go"), opened("odd"))
        assertEquals(json("""{"patch":{"mcpServers":{"odd":{"enabled":false,"note":1,"transport":{"type":"stdio","command":"go","args":["","two\nlines"],"env":[],"timeout":5}}}}}"""), mac.heard().single().second)
    }

    @Test fun `another address signs out of the old one first`() {
        val mac = mac()
        save(draft("notes").copy(address = "https://new.example.com/mcp"), opened("notes"))
        assertEquals(listOf("mcpGateway.signOut" to json("""{"server":"notes"}"""), "server.updateSettings" to json("""{"patch":{"mcpServers":{"notes":{"enabled":false,"transport":{"type":"http","url":"https://new.example.com/mcp","headers":[]}}}}}""")), mac.heard())
        // Without that, nothing is saved.
        mac.mac.answers["mcpGateway.signOut"] = { throw dev.mako.vita.code.testing.Refusal("McpSignInError", "The keychain is locked.") }
        val words = runCatching { save(draft("tickets").copy(address = "https://new.example.com/mcp"), opened("tickets")) }.exceptionOrNull()?.message
        assertEquals("The keychain is locked.", words)
        assertEquals(1, mac.heard().count { it.first == "server.updateSettings" })
    }

    @Test fun `what somebody else did in the meantime is not undone`() {
        val mac = mac()
        val opened = opened("notes")
        val draft = draft("notes").copy(address = "https://new.example.com/mcp")
        mac.mac.answers["mcpGateway.signOut"] = { mac.put(JsonObject(mac.tools - "notes")); while ("notes" in host.config.value!!.settings["mcpServers"].obj()!!) Thread.sleep(5); json("{}") }
        assertEquals("removed while it signed out", ToolSaved.Gone, save(draft, opened))
        assertEquals("removed before", ToolSaved.Gone, save(draft, opened))
        val database = opened("database")
        val mine = draft("database").copy(command = "bunx")
        mac.put(json("""{"database":{"enabled":true,"transport":{"type":"stdio","command":"deno","args":[],"env":[]}}}"""))
        until("changed") { opened("database") != database }
        assertEquals(ToolSaved.Changed, save(mine, database))
        assertEquals(0, mac.heard().count { it.first == "server.updateSettings" })
    }

    @Test fun `a new one never takes the place of one that is there`() {
        val mac = mac()
        val before = mac.tools
        assertEquals(ToolSaved.Taken, save(ToolDraft("tickets", command = "npx")))
        assertEquals(before to 0, mac.tools to mac.heard().size)
    }

    @Test fun `turned off elsewhere it stays off`() {
        val mac = mac()
        val opened = opened("database")
        mac.put(JsonObject(mac.tools + ("database" to JsonObject(opened + ("enabled" to JsonPrimitive(false))))))
        until("off") { opened("database") != opened }
        save(draft("database").copy(command = "bunx"), opened)
        assertEquals(JsonPrimitive(false), mac.tools["database"].obj()!!["enabled"])
    }

    @Test fun `an older computer that drops the client is noticed`() {
        mac(knowsClients = false)
        assertEquals(ToolSaved.WithoutClient, save(ToolDraft("mail", true, address = "https://mail.example.com", client = ToolClient(true, "me"))))
        assertEquals(ToolSaved.Done, save(ToolDraft("wiki", true, address = "https://wiki.example.com")))
    }

    @Test fun `a refusal comes in the computer's own words`() {
        val mac = mac()
        mac.refuses = "Your organization allows no servers."
        assertEquals("Your organization allows no servers.", runCatching { save(ToolDraft("files", command = "npx")) }.exceptionOrNull()?.message)
    }

    @Test fun `removing one signs out first where there is an address`() {
        val mac = mac()
        runBlocking { removeTool(host, "tickets", true); removeTool(host, "database", false) }
        assertEquals(
            listOf("mcpGateway.signOut" to json("""{"server":"tickets","removingFrom":null}"""), "server.updateSettings" to json("""{"patch":{"mcpServers":{"tickets":null}}}"""), "server.updateSettings" to json("""{"patch":{"mcpServers":{"database":null}}}""")),
            mac.heard(),
        )
        assertEquals(setOf("notes"), mac.tools.keys)
        assertEquals(JsonNull, mac.heard()[0].second["removingFrom"])
    }

    @Test fun `nothing says what is in a draft`() {
        val draft = ToolDraft("files", command = "npx", args = listOf("--key=hunter2"), variables = listOf(ToolVariable(1, "KEY", "hunter2")), client = ToolClient(true, "me", "hunter2"))
        for (one in listOf(draft, draft.client, draft.variables[0], draft.variables, draft.problems(emptySet()))) assertFalse("$one", "hunter2" in "$one")
        // Not even when a computer sends one by mistake.
        val leaked = ToolDraft.of("x", json("""{"type":"http","url":"https://a.b","headers":[{"name":"A","value":"hunter2","sensitive":true}],"oauth":{"clientId":"c","clientSecret":{"value":"hunter2","sensitive":true}}}"""))
        assertTrue(leaked.variables[0].keeps && leaked.variables[0].value.isEmpty() && leaked.client.saved && leaked.client.secret.isEmpty())
        assertFalse("hunter2" in leaked.transport(null).toString())
    }
}

class ToolDraftTest {
    private fun ToolDraft.wrong(vararg taken: String) = problems(taken.toSet()).map { listOfNotNull(it.field, it.wrong, it.variable) }

    @Test fun `each field says what is wrong with it, in the order of the page`() {
        assertEquals(listOf(listOf(ToolField.Name, ToolWrong.Missing), listOf(ToolField.Command, ToolWrong.Missing)), ToolDraft().wrong())
        assertEquals(listOf(listOf(ToolField.Name, ToolWrong.Missing), listOf(ToolField.Address, ToolWrong.Missing)), ToolDraft(http = true).wrong())
        val fine = ToolDraft("a", command = "b")
        assertEquals(emptyList<Any>(), fine.wrong("b"))
        for (name in listOf("A", "1a", "a b", "ä", "a".repeat(49), "-a")) assertEquals(name, listOf(listOf(ToolField.Name, ToolWrong.Name)), fine.copy(name = name).wrong())
        for (name in listOf("b", " b ", "t3-code", "t3-code-direct")) assertEquals(name, listOf(listOf(ToolField.Name, ToolWrong.Taken)), fine.copy(name = name).wrong("b"))
        assertEquals(emptyList<Any>(), fine.copy(name = "a".repeat(48)).wrong())
        val many = fine.copy(variables = listOf(ToolVariable(1, "", "x"), ToolVariable(2, "A B", "x"), ToolVariable(3, "K", "x"), ToolVariable(4, "K", ""), ToolVariable(5, "k", "", secret = false), ToolVariable(6), ToolVariable(7, "S", "", savedAs = "S")))
        assertEquals(listOf(listOf(ToolField.Variable, ToolWrong.Missing, 1), listOf(ToolField.Variable, ToolWrong.Spaces, 2), listOf(ToolField.Variable, ToolWrong.Twice, 4), listOf(ToolField.Variable, ToolWrong.Value, 4)), many.wrong())
        assertTrue("headers know no capitals", listOf(ToolField.Variable, ToolWrong.Twice, 5) in many.copy(http = true, address = "https://a.b").wrong())
        val client = ToolDraft("a", true, address = "https://a.b", client = ToolClient(true, " ", issuer = "id.example.com", tokens = "ftp://x"))
        assertEquals(listOf(listOf(ToolField.Client, ToolWrong.Missing), listOf(ToolField.Issuer, ToolWrong.Address), listOf(ToolField.Tokens, ToolWrong.Address)), client.wrong())
        assertEquals("what is turned off is not asked about", emptyList<Any>(), client.copy(client = client.client.copy(own = false)).wrong())
    }

    @Test fun `an address may leave parts to the computer`() {
        for (fine in listOf("https://a.b/mcp", "http://localhost:3000", "\${BASE}/mcp", "\${env:BASE}", "https://\${HOST}/mcp", "http://localhost:\${PORT}/mcp", "http://localhost:3\${PORT}", "https://a.b/\${X:-default value}")) assertTrue(fine, isToolAddress(fine))
        for (wrong in listOf("a.b/mcp", "ftp://a.b", "https://", "localhost:3000", "\$HOST/mcp")) assertFalse(wrong, isToolAddress(wrong))
    }

    @Test fun `a server from an agent gets a name T3 Code takes`() {
        assertEquals("my-server", importedName("My Server!", emptySet()))
        assertEquals("my-server-3", importedName("My Server!", setOf("my-server", "my-server-2")))
        assertEquals("t3-code-2", importedName("t3-code", emptySet()))
        assertEquals("server", importedName("数据库", emptySet()))
        val long = importedName("x".repeat(60), setOf("x".repeat(48)))
        assertEquals("x".repeat(46) + "-2", long)
        assertTrue(isImportedName("x".repeat(60), long) && emptyList<Any>() == ToolDraft(long, command = "c").wrong())
    }

    @Test fun `one that was added and left alone is no change`() {
        val draft = ToolDraft("a", command = "b", variables = listOf(ToolVariable(4, "K", "v")))
        assertEquals(draft, draft.copy(variables = draft.variables + draft.nextVariable()).filled)
        assertEquals(5, draft.nextVariable().id)
    }
}
