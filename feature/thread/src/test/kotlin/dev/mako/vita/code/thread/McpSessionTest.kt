package dev.mako.vita.code.thread

import android.app.Application
import android.net.Uri
import android.webkit.PermissionRequest
import dev.mako.vita.protocol.McpAppReference
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What an app of the conversation may do and hears. There is no web view here that could load one, so its document is
 * put in by hand. One test, since Compose keeps one dispatcher for each process.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class McpSessionTest {
    private class Wants(private vararg val what: String) : PermissionRequest() {
        val said = ArrayList<String>()
        override fun getOrigin(): Uri = Uri.EMPTY
        override fun getResources(): Array<String> = arrayOf(*what)
        override fun grant(resources: Array<String>) { said += "granted" }
        override fun deny() { said += "denied" }
    }

    /** The document of [session], and what is said to the app in it. */
    private class Loaded(host: ThreadHost, val session: McpSession) {
        val told = ArrayList<JsonObject>()
        private val kind = McpSession::class.java.declaredClasses.first { it.simpleName == "Document" }
        private val own = kind.declaredConstructors.first { it.parameterCount == 3 }.apply { isAccessible = true }.newInstance("secret", "https://app.invalid", "https://app.invalid/page")
        private val requests = McpSession::class.java.declaredClasses.first { it.simpleName == "Requests" }.declaredConstructors.first { it.parameterCount == 2 }.apply { isAccessible = true }.newInstance(session, own) as McpAppRequests
        val bridge = McpBridge(session.app, "1.0", host.mediaParts.scope, requests) { told += it }

        init {
            kind.getDeclaredField("bridge").apply { isAccessible = true }.set(own, bridge)
            McpSession::class.java.getDeclaredField("document").apply { isAccessible = true }.set(session, own)
            says("""{"id":1,"method":"ui/initialize","params":{}}""")
            says("""{"method":"ui/notifications/initialized"}""")
        }

        fun says(message: String) = bridge.receive(JsonObject(WireJson.parseToJsonElement(message).obj()!! + ("jsonrpc" to WireJson.parseToJsonElement("\"2.0\""))), false)
        fun asks(request: PermissionRequest) { McpSession::class.java.getDeclaredMethod("permit", kind, PermissionRequest::class.java).apply { isAccessible = true }.invoke(session, own, request) }
        fun heard(method: String) = told.count { it["method"].str() == method }
    }

    @Test fun `an app out of sight gets no camera, and one that leaves the full screen goes on`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val host = stage.host
            fun app() = McpSession(host, McpAppReference(server = "Notes", tool = "open", resourceUri = "ui://notes", attachmentId = "file", permissions = McpAppReference.Permissions(camera = true, microphone = true)), "t", TurnItem("i", "dynamic_tool", "t", "r", ordinal = 1, status = "completed", updatedAt = 1))

            val asking = Loaded(host, app())
            host.mediaParts.permissions = { _, answer -> answer.complete(true) }
            val unseen = Wants(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
            asking.asks(unseen)
            stage.turn(200)
            assertEquals("nobody sees the app, so the answer is no", listOf("denied"), unseen.said)

            val full = Loaded(host, app())
            host.mediaParts.page = full.session
            full.says("""{"method":"ui/notifications/request-teardown"}""")
            stage.turn(2_500)
            assertEquals("it is back in its row", null, host.mediaParts.page)
            assertEquals("and was not told to end", 0, full.heard("ui/resource-teardown"))
            full.says("""{"id":7,"method":"ping"}""")
            assertEquals("7", full.told.last()["id"].str() ?: full.told.last()["id"].toString())
            assertTrue(full.session.stage != McpSession.Stage.Closed)

            val inline = Loaded(host, app())
            inline.says("""{"method":"ui/notifications/request-teardown"}""")
            stage.turn(2_500)
            assertEquals("in its row it is told, and closed", 1, inline.heard("ui/resource-teardown"))
            assertEquals(McpSession.Stage.Closed, inline.session.stage)
        } finally {
            stage.end()
        }
    }
}
