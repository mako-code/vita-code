package dev.mako.vita.code.thread

import dev.mako.vita.protocol.McpAppReference
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class McpBridgeTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).obj()!!

    private open inner class Fake : McpAppRequests {
        val seen = ArrayList<String>()
        var theme = "dark"
        var mode = "inline"
        var height: Double? = null
        var closed = false
        var hold: CompletableDeferred<Unit>? = null
        var files: List<McpDownload> = emptyList()

        override fun context() = json("""{"theme":"$theme","displayMode":"$mode","availableDisplayModes":["inline","fullscreen"],"platform":"mobile"}""")
        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject {
            hold?.await()
            if (name == "delete") throw McpRefusal("Declined by the user.")
            seen += "$name $arguments"
            return json("""{"content":[{"type":"text","text":"done"},{"type":"image"}],"structuredContent":null,"_meta":null}""")
        }
        override suspend fun readResource(uri: String): JsonElement = json("""{"contents":[]}""").also { seen += uri }
        override suspend fun openLink(url: String) { seen += url }
        override suspend fun sendMessage(text: String) { seen += text }
        override suspend fun updateModelContext(content: JsonArray?, structured: JsonObject?) { seen += "$content $structured" }
        override suspend fun changeDisplayMode(mode: String, active: Boolean): String {
            if (active) this.mode = mode
            return this.mode
        }
        override suspend fun download(files: List<McpDownload>) {
            this.files = files
            if (files.size > 1) throw McpRefusal("Declined by the user.")
        }
        override fun close() { closed = true }
        override fun resize(height: Double) { this.height = height }
    }

    private val app = McpAppReference("a", "weather", "get", "ui://weather", McpAppReference.Csp(connectDomains = listOf("https://api.test")), McpAppReference.Permissions(camera = true))
    private val sent = ArrayList<JsonObject>()
    private val fake = Fake()

    private fun TestScope.bridge() = McpBridge(app, "1", backgroundScope, fake) { sent += it }
    private fun McpBridge.hear(text: String, active: Boolean = false) = receive(Json.parseToJsonElement(text), active)
    private fun McpBridge.start(modes: String = """["inline","fullscreen"]""") {
        hear("""{"jsonrpc":"2.0","id":"init","method":"ui/initialize","params":{"appCapabilities":{"availableDisplayModes":$modes}}}""")
        hear("""{"jsonrpc":"2.0","method":"ui/notifications/initialized"}""")
        sent.clear()
    }
    private fun errorOf(id: Int) = sent.single { it["id"] == JsonPrimitive(id) }["error"].obj()
    private fun code(id: Int) = errorOf(id)?.get("code").toString()
    private fun test(body: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { body() }

    @Test
    fun `starts, then gives the call and later its result once`() = test {
        val bridge = bridge()
        bridge.setToolCall(McpBridge.ToolCall(json("""{"city":"Oslo"}"""), null))
        bridge.hear("""{"jsonrpc":"2.0","id":1,"method":"ui/initialize","params":{"protocolVersion":"x"}}""")
        val answer = sent.single()["result"].obj()!!
        assertEquals("2026-01-26", answer["protocolVersion"].str())
        assertEquals(json("""{"csp":{"connectDomains":["https://api.test"]},"permissions":{"camera":{}}}"""), answer["hostCapabilities"].obj()!!["sandbox"])
        assertEquals("inline", answer["hostContext"].obj()!!["displayMode"].str())
        bridge.hear("""{"jsonrpc":"2.0","method":"ui/notifications/initialized"}""")
        bridge.setToolCall(McpBridge.ToolCall(json("""{"city":"Oslo"}"""), json("""{"content":[{"type":"text","text":"Sunny"}],"_meta":null}""")))
        bridge.setToolCall(McpBridge.ToolCall(json("""{"city":"Bergen"}"""), json("""{"content":[]}""")))
        assertEquals(
            listOf(
                json("""{"jsonrpc":"2.0","method":"ui/notifications/tool-input","params":{"arguments":{"city":"Oslo"}}}"""),
                json("""{"jsonrpc":"2.0","method":"ui/notifications/tool-result","params":{"content":[{"type":"text","text":"Sunny"}]}}"""),
            ),
            sent.drop(1),
        )
    }

    @Test
    fun `tool calls answer with a clean result or the refusal`() = test {
        val bridge = bridge().apply { start() }
        bridge.hear("""{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"refresh"}}""")
        bridge.hear("""{"jsonrpc":"2.0","id":8,"method":"tools/call","params":{"name":"delete","arguments":{}}}""")
        bridge.hear("""{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"x","arguments":[1]}}""")
        assertEquals(json("""{"content":[{"type":"text","text":"done"}]}"""), sent[0]["result"])
        assertEquals("Declined by the user.", errorOf(8)?.get("message").str())
        assertEquals("-32602", code(9))
        assertEquals(listOf("refresh {}"), fake.seen)
    }

    @Test
    fun `refuses what is malformed, unknown, too large or too much`() = test {
        val bridge = bridge().apply { start() }
        bridge.hear("""{"jsonrpc":"2.0","id":1,"method":"ui/open-link","params":{"url":"javascript:x"}}""")
        bridge.hear("""{"jsonrpc":"2.0","id":2,"method":"ui/open-link","params":{"url":"intent://x"}}""")
        bridge.hear("""{"jsonrpc":"2.0","id":3,"method":"sampling/createMessage"}""")
        bridge.hear("""{"jsonrpc":"2.0","id":4,"method":"ui/message","params":{"role":"assistant"}}""")
        bridge.hear("""{"jsonrpc":"2.0","id":5,"method":"ui/message","params":{"role":"user","content":[{"type":"image","data":"x"}]}}""")
        bridge.hear("""{"jsonrpc":"2.0","id":6,"method":"ui/message","params":{"role":"user","content":{"type":"text","text":"  "}}}""")
        bridge.hear("""{"jsonrpc":"2.0","id":7,"method":"ping","params":{"x":"${"é".repeat(140_000)}"}}""")
        bridge.hear("""{"jsonrpc":"1.0","id":8,"method":"ping"}""")
        bridge.hear("""[1]""")
        assertEquals(listOf("-32602", "-32602", "-32601", "-32602", "-32602", "-32602", "-32600"), sent.map { it["error"].obj()!!["code"].toString() })
        assertTrue(fake.seen.isEmpty())
        sent.clear()
        val hold = CompletableDeferred<Unit>().also { fake.hold = it }
        repeat(17) { bridge.hear("""{"jsonrpc":"2.0","id":${it + 100},"method":"tools/call","params":{"name":"poll"}}""") }
        assertEquals("Too many requests in flight.", sent.single()["error"].obj()!!["message"].str())
        hold.complete(Unit)
        assertEquals(17, sent.size)
    }

    @Test
    fun `messages come as one block or several`() = test {
        val bridge = bridge().apply { start() }
        bridge.hear("""{"jsonrpc":"2.0","id":1,"method":"ui/message","params":{"role":"user","content":{"type":"text","text":" one "}}}""")
        bridge.hear("""{"jsonrpc":"2.0","id":2,"method":"ui/message","params":{"role":"user","content":[{"type":"text","text":"two"},{"type":"text","text":"three"}]}}""")
        assertEquals(listOf("one", "two\nthree"), fake.seen)
    }

    @Test
    fun `full screen needs both sides to offer it and a tap`() = test {
        val bridge = bridge().apply { start() }
        fun ask(id: Int, mode: String, active: Boolean): String? {
            bridge.hear("""{"jsonrpc":"2.0","id":$id,"method":"ui/request-display-mode","params":{"mode":"$mode"}}""", active)
            return sent.last()["result"].obj()!!["mode"].str()
        }
        assertEquals("inline", ask(1, "pip", true))
        assertEquals("inline", ask(2, "fullscreen", false))
        assertEquals("fullscreen", ask(3, "fullscreen", true))
        sent.clear()
        bridge.contextChanged()
        assertEquals(json("""{"displayMode":"fullscreen"}"""), sent.single()["params"])
        bridge.contextChanged()
        assertEquals(1, sent.size)

        fake.mode = "inline"
        val shy = bridge().apply { start("""["inline"]""") }
        shy.hear("""{"jsonrpc":"2.0","id":4,"method":"ui/request-display-mode","params":{"mode":"fullscreen"}}""", true)
        assertEquals("inline", sent.last()["result"].obj()!!["mode"].str())
        assertEquals("inline", fake.mode)
    }

    @Test
    fun `reads files and gives them safe names`() = test {
        val bridge = bridge().apply { start() }
        val file = """{"type":"resource","resource":{"uri":"file:///a/report.csv?v=2#p","mimeType":"text/csv","text":"a,b"}}"""
        bridge.hear("""{"jsonrpc":"2.0","id":1,"method":"ui/download-file","params":{"contents":[$file]}}""")
        val got = fake.files.single() as McpDownload.Embedded
        assertEquals("report.csv", got.name)
        assertArrayEquals("a,b".toByteArray(), got.bytes)
        bridge.hear("""{"jsonrpc":"2.0","id":2,"method":"ui/download-file","params":{"contents":[$file,{"type":"resource_link","uri":"ui://x/export"}]}}""")
        assertEquals(json("""{"isError":true}"""), sent.last()["result"])
        bridge.hear("""{"jsonrpc":"2.0","id":3,"method":"ui/download-file","params":{"contents":[{}]}}""")
        assertEquals("-32602", code(3))
        assertEquals("-..-etc-passwd", mcpDownloadName(null, "/../etc/passwd"))
        assertEquals("download", mcpDownloadName(null, ".."))
        assertEquals("bashrc", mcpDownloadName(null, ".bashrc"))
        val long = mcpDownloadName(null, "a".repeat(199) + "😀.csv")
        assertEquals("a".repeat(199), long)
        assertNull(mcpResourceBytes(json("""{"blob":"%%%"}""")))
    }

    @Test
    fun `only well formed heights and the app's own wish to close count`() = test {
        val bridge = bridge().apply { start() }
        bridge.hear("""{"jsonrpc":"2.0","method":"ui/notifications/size-changed","params":{"height":"12"}}""")
        assertNull(fake.height)
        bridge.hear("""{"jsonrpc":"2.0","method":"ui/notifications/size-changed","params":{"height":321.5}}""")
        assertEquals(321.5, fake.height!!, 0.0)
        bridge.hear("""{"jsonrpc":"2.0","method":"ui/notifications/request-teardown"}""")
        assertTrue(fake.closed)
    }

    @Test
    fun `teardown waits for the app, but not for long, and nothing is sent afterwards`() = test {
        val bridge = bridge().apply { start() }
        var done = false
        val ending = backgroundScope.launch { bridge.teardown(); done = true }
        val ask = sent.single()
        assertEquals("ui/resource-teardown", ask["method"].str())
        assertFalse(done)
        bridge.hear("""{"jsonrpc":"2.0","id":${ask["id"]},"result":{}}""")
        ending.join()
        sent.clear()
        bridge.hear("""{"jsonrpc":"2.0","id":1,"method":"ping"}""")
        assertTrue(sent.isEmpty())

        done = false
        val silent = bridge().apply { start() }
        backgroundScope.launch { silent.teardown(); done = true }
        advanceTimeBy(1_900)
        assertFalse(done)
        advanceTimeBy(200)
        assertTrue(done)
    }
}
