package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AcpRegistryTest {
    private fun json(raw: String) = WireJson.parseToJsonElement(raw).obj()!!
    private fun record(id: String, icon: String = "") = """{"name":"Weather","version":"1","id":"$id","integrity":"registry","distribution":"binary","icon":"$icon"}"""

    @Test fun `registry search is bounded and keeps only supported distinct agents outside the built-in choices`() {
        assertEquals(json("""{"query":"","limit":512}"""), AcpAgent.search("  "))
        assertEquals("x".repeat(120), AcpAgent.search(" " + "x".repeat(170))["query"].str())
        assertNull(AcpAgent.read(json("{}")))
        val ids = listOf("weather", "weather", "../file", "codex-acp", "antigravity-acp", "claude-acp", "CUSTOM", "b.c-1")
        val response = json("""{"agents":[${ids.joinToString { record(it) }},${record("other").replace("binary", "future")}]}""")
        assertEquals(listOf("weather", "b.c-1"), AcpAgent.read(response)?.map { it.id })
    }

    @Test fun `registration carries the official icon and stays bound to the reviewed distribution and version`() {
        fun read(icon: String) = AcpAgent.read(json("""{"agents":[${record("weather", icon)}]}"""))!!.single()
        val accepted = "https://cdn.agentclientprotocol.com/weather.svg"
        for (icon in listOf("http://cdn.agentclientprotocol.com/test", "https://cdn.agentclientprotocol.com.other/a",
            "https://me@cdn.agentclientprotocol.com/a", "https://cdn.agentclientprotocol.com:88/a", "file:///private", "broken [")) {
            assertNull(read(icon).instance()["config"].obj()?.get("registryIconUrl"))
        }
        val agent = read(accepted)
        assertEquals(accepted, agent.instance()["config"].obj()!!["registryIconUrl"].str())
        assertEquals("weather", agent.instance().registryAgentId())
        assertNull(json("""{"driver":"acpRegistry","config":{"agentId":"weather","source":"local"}}""").registryAgentId())
        assertEquals(json("""{"agentId":"weather"}"""), agent.prepare())
        val result = json("""{"agentId":"weather","version":"1","distribution":"binary","prepared":true}""")
        assertTrue(agent.prepared(result))
        for (field in listOf("agentId", "version", "distribution", "prepared")) {
            assertFalse(agent.prepared(JsonObject(result + (field to JsonPrimitive("other")))))
        }
    }

    private val provider = ServerProvider("work", AcpDriver, nativeSessions = ServerProvider.NativeSessions(true, true, true, true))
    private fun page(entries: String, cursor: String = "") =
        json("""{"sessions":[$entries],"canDelete":true,"canLoad":true,"canResume":false,"nextCursor":null$cursor}""")
    private fun session(id: String, thread: String = "null", pending: Boolean = false) =
        """{"sessionId":"$id","title":"Review","updatedAt":"2026-03-02","cwd":"/repo","importedThreadId":$thread,"nativeHistoryPending":$pending}"""

    @Test fun `long cursors are opaque, loops rejected and duplicate sessions updated in place`() {
        val cursor = "x".repeat(4096) + "/?="
        val first = page(session("old"), ""","longNextCursor":"$cursor"""")
        val one = AcpSessions().append(first)!!
        assertEquals(cursor, one.listInput("work", "project")["cursor"].str())
        assertNull(one.append(first))
        val both = one.append(page(session("old", "\"chat\"") + "," + session("new")))!!
        assertNull(both.next)
        assertEquals(listOf("old", "new"), both.sessions.map { it.id })
        assertEquals("chat", both.sessions.first().threadId)
        assertNull(both.append(json("{}")))
    }

    @Test fun `only the project and session travel on delete, never an imported session or a stale reference`() {
        val initial = AcpSessions().append(page(listOf(session("one"), session("two", "\"chat\""), session("three", "\"missing\"", true)).joinToString()))!!
        val (fresh, imported, partial) = initial.sessions
        fun request(item: AcpSession, remove: Boolean = true) = initial.actionInput(provider, "project", item, remove)
        assertEquals(json("""{"instanceId":"work","projectId":"project","sessionId":"one"}"""), request(fresh))
        assertEquals(json("""{"instanceId":"work","projectId":"project","sessionId":"three","updatedAt":"2026-03-02","title":"Review"}"""), request(partial, false))
        assertNull(request(imported))
        assertNull(request(imported, false))
        assertNull(request(partial))
        assertNull(request(fresh.copy(id = "changed")))
        assertNull(initial.copy(canDelete = false).actionInput(provider, "project", fresh, true))
        assertNull(initial.actionInput(provider.copy(nativeSessions = null), "project", fresh, true))
        assertNull(initial.actionInput(provider.copy(enabled = false), "project", fresh, true))
        assertTrue(AcpSessions().append(page(session("bad", "false")))!!.sessions.isEmpty())
    }

    @Test fun `agent login only accepts a named HTTPS destination and never prints credentials`() {
        fun read(url: String) = AcpSignIn.read(json("""{"elicitationId":"item","url":"$url","message":"Unlock"}"""))
        for (invalid in listOf("https:bad", "file:///local", "http://example.org", "https://other.example@evil.example/token", "javascript:void(0)")) {
            assertNull(read(invalid))
        }
        val safe = read("https://sso.example/auth?ticket=private")!!
        assertEquals("sso.example", safe.host)
        assertFalse("ticket" in safe.toString())
    }
}
