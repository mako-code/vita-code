package dev.mako.vita.code.data

import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectStorageTest {
    @Test
    fun `a machine saved before routes existed still connects`() {
        val old = """{"id":"env","label":"Mac","baseUrl":"http://192.168.1.4:3773/","credential":{"type":"dev.mako.vita.protocol.Credential.Dpop","token":"t","expiresAtMs":9}}"""
        val saved = WireJson.decodeFromString(SavedEnvironmentReader, old)
        assertEquals("http://192.168.1.4:3773/", saved.baseUrl)
        assertEquals(Credential.Dpop("t", 9), saved.routes.single().credential)
        assertTrue(saved.enabled)
        val again = WireJson.decodeFromString(SavedEnvironmentReader, WireJson.encodeToString(SavedEnvironment.serializer(), saved.copy(pinned = true)))
        assertEquals(saved.copy(pinned = true), again)
        assertEquals("", again.mediaKey)
    }

    @Test
    fun `a computer keeps its own image cache on restart and an unrelated login starts fresh`() {
        val first = SavedEnvironment("env", "Mac", mediaKey = "one")
        val back = WireJson.decodeFromString(SavedEnvironmentReader, WireJson.encodeToString(SavedEnvironment.serializer(), first))
        fun image(machine: SavedEnvironment) = AssetUrl("signed", 0, "same", cacheTag = machine.mediaKey).cacheRevision
        assertEquals(image(first), image(back))
        assertFalse(image(first) == image(back.copy(mediaKey = "two")))
    }

    @Test
    fun `only native icons named by a path need permission to read files`() {
        fun icon(tag: String) = AssetRef("env", WireJson.parseToJsonElement("""{"_tag":"native-app-icon","app":{"_tag":"$tag"}}""").obj()!!)
        val chats = setOf(Scope.OrchestrationRead.wire)
        val files = setOf(Scope.FilesystemRead.wire)
        assertTrue(icon("app-path").readable(files))
        assertFalse(icon("app-path").readable(chats))
        assertTrue(icon("bundle-id").readable(chats))
        assertFalse(icon("bundle-id").readable(files))
        assertTrue(AssetRef.projectIcon("env", "/shop", null).readable(chats))
        assertTrue(AssetRef.media("env", "t", "shop.png").readable(null))
    }

    @Test
    fun `old servers grant broad permissions and new ones exactly what they say`() {
        fun scopes(json: String) = grantedScopes(WireJson.parseToJsonElement(json).obj())
        assertTrue("settings:write" in scopes("""{"authenticated":true,"scopes":["orchestration:operate"]}""")!!)
        assertFalse("settings:write" in scopes("""{"authenticated":true,"scopes":["orchestration:operate"],"permissions":["orchestration:operate"]}""")!!)
        assertEquals(emptySet<String>(), scopes("""{"authenticated":false}"""))
    }

    @Test
    fun `only a session with nothing but old permissions is asked to pair again`() {
        fun legacy(json: String) = legacyPermissions(WireJson.parseToJsonElement(json).obj())
        assertTrue(legacy("""{"authenticated":true,"scopes":[],"permissions":["orchestration:read","review:write","access:read"]}"""))
        assertFalse("has a new one", legacy("""{"authenticated":true,"permissions":["orchestration:read","settings:write"]}"""))
        assertFalse("nothing of it was split", legacy("""{"authenticated":true,"permissions":["access:read"]}"""))
        assertFalse("an old server", legacy("""{"authenticated":true,"scopes":["orchestration:read"]}"""))
        assertFalse(legacy("""{"authenticated":false,"permissions":["orchestration:read"]}"""))
    }

    @Test
    fun `pairing an address again begins a new session, reordering does not`() {
        val old = SavedRoute("paired:http://10.0.0.2", "http://10.0.0.2/", Credential.Bearer("old"))
        val again = old.copy(credential = Credential.Bearer("new"))
        val other = SavedRoute("paired:http://10.0.0.3", "http://10.0.0.3/", Credential.Bearer("x"))
        val borrower = SavedRoute("learned:http://10.0.0.4@${old.id}", "http://10.0.0.4/", learned = true, borrows = old.id)
        assertTrue(mustReconnect(old, listOf(old, other), listOf(again, other)))
        assertTrue("it uses the replaced sign-in", mustReconnect(borrower, listOf(old, borrower), listOf(again, borrower)))
        assertTrue(mustReconnect(old, listOf(old, other), listOf(other)))
        assertFalse(mustReconnect(old, listOf(old, other), listOf(other, old)))
        assertFalse("another address was paired", mustReconnect(old, listOf(old, other), listOf(old, other.copy(credential = Credential.Bearer("y")))))
        assertFalse(mustReconnect(SavedRoute.Relay, listOf(SavedRoute.Relay), listOf(SavedRoute.Relay, old)))
    }

    @Test
    fun `a machine that answers with an error is not called silent`() {
        val words = dev.mako.vita.protocol.ConnectWords.current
        val told = problemOf(HttpStatusException(500, null, "x", WireJson.parseToJsonElement("""{"_tag":"EnvironmentInternalError","code":"internal_error","traceId":"trace-500"}""")), null, "Mac")
        assertEquals(listOf<Any?>(words.machineError("Mac"), LinkPart.Machine, LinkTrouble.Other, 500, "trace-500"), listOf(told.message, told.part, told.trouble, told.status, told.traceId))
        fun socket(status: Int?) = problemOf(dev.mako.vita.protocol.SocketClosedException("closed", status), SavedRoute.Relay, "Mac")
        assertEquals(words.machineError("Mac") to LinkPart.Machine, socket(500).let { it.message to it.part })
        for (between in listOf(502, 503, 504, null)) assertEquals("$between", words.machineLost("Mac") to LinkPart.Tunnel, socket(between).let { it.message to it.part })
    }

    @Test
    fun `only the machine's own refusal asks to pair again`() {
        fun error(status: Int, body: String) = HttpStatusException(status, null, "x", WireJson.parseToJsonElement(body))
        assertEquals(LinkTrouble.Refused, problemOf(error(401, """{"reason":"invalid_credential"}"""), SavedRoute.Relay, "Mac").trouble)
        assertEquals(LinkTrouble.Clock, problemOf(error(401, """{"dpopFailureReason":"time_window"}"""), null, "Mac").trouble)
        assertFalse(problemOf(error(503, "{}"), null, "Mac").lasting)
        assertEquals(LinkPart.Tunnel, problemOf(java.net.ConnectException(), SavedRoute.Relay, "Mac").part)
    }
}
