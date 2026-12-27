package dev.mako.vita.code.thread

import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.junit.runner.RunWith
import org.junit.Before
import java.io.File
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.Language
import android.app.Application
import dev.mako.vita.code.ui.pageTheme
import androidx.compose.ui.graphics.Color
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.protocol.ClientIdentity
import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.ShellReducer
import dev.mako.vita.protocol.SoftwareDpopKey
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Checks the wire calls of pages, apps and pictures against a real server when VITA_TEST_URL and VITA_TEST_CODE are set. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ThreadMediaLiveTest {
    @Before fun language() = Language.start(RuntimeEnvironment.getApplication(), Prefs(File(RuntimeEnvironment.getApplication().filesDir, "prefs.json"), CoroutineScope(Dispatchers.Unconfined)))

    private val colors = VitaColors(
        dark = true, ground = Color.Black, raised = Color.DarkGray, lifted = Color.Gray, line = Color.Gray, ink = Color.White, muted = Color.LightGray, faint = Color.Gray,
        accent = Color.White, onAccent = Color.Black, amber = Color.Yellow, iris = Color.Blue, mint = Color.Green, rose = Color.Red, violet = Color.Magenta, silver = Color.LightGray,
    )

    @Test
    fun `the server takes what this module sends`() = runBlocking {
        val address = System.getenv("VITA_TEST_URL")
        val code = System.getenv("VITA_TEST_CODE")
        assumeTrue(address != null && code != null)
        val http = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = ClientIdentity("Vita media test", "0.0.1", false)
        val base = address!!.toHttpUrl()
        val api = EnvironmentApi(http, base, SoftwareDpopKey.generate())
        withTimeout(60_000) {
            val descriptor = api.descriptor()
            val credential = api.redeem(code!!, client, descriptor.has("accessTokenRenewal"))
            val socket = api.openSocket(http, credential, scope, descriptor.ackWindow)
            socket.awaitOpen()
            val shell = ShellReducer()
            socket.stream("orchestration.subscribeShell", buildJsonObject { put("requestCompletionMarker", true) }).first { shell.apply(it.obj()!!); shell.shell.live }

            suspend fun tag(block: suspend () -> Unit): String? = try { block(); fail("expected a refusal"); null } catch (error: RpcException) { error.errorTag }
            suspend fun sign(resource: JsonObject) = socket.call("assets.createUrl", buildJsonObject { put("resource", resource) }).obj()!!

            // The theme stream stays open and silent. A payload the server does not take ends it at once.
            assertTrue(descriptor.has("htmlPreviewTheme"))
            val thread = shell.shell.threads.values.first()
            assertEquals(null, withTimeoutOrNull(1_500) {
                socket.stream("subscribeHtmlPreviewTheme", buildJsonObject { put("threadId", thread.id); put("theme", pageTheme(colors).preview) }).collect { }
                "ended"
            })

            // An app's document comes with a proof, and carries it in its first script.
            val html = "<!doctype html><p>hello</p>".toByteArray()
            val upload = socket.call("attachments.createUploadUrl", buildJsonObject { put("type", "file"); put("name", "app.html"); put("mimeType", "text/html"); put("sizeBytes", html.size) }).obj()!!
            val id = upload["attachmentId"].str()!!
            try {
                http.newCall(Request.Builder().url(base.resolve(upload["relativeUrl"].str()!!)!!).post(html.toRequestBody()).build()).execute().use { assertTrue(it.isSuccessful) }
                val plain = attachmentRef("e", id, "app.html", "text/html").resource
                assertEquals(null, sign(plain)["mcpAppDocumentProof"])
                val signed = sign(JsonObject(plain + buildJsonObject { put("renderIntent", "mcp-app"); put("mcpAppDocumentId", UUID.randomUUID().toString()) }))
                val proof = signed["mcpAppDocumentProof"].str()
                assertNotNull(proof)
                val source = base.resolve(signed["relativeUrl"].str()!!)!!.newBuilder().setQueryParameter("t3-color-scheme", "dark").build()
                http.newCall(Request.Builder().url(source).header("Sec-Fetch-Mode", "navigate").header("Sec-Fetch-Dest", "iframe").build()).execute().use { response ->
                    val page = response.body.string()
                    assertEquals(200, response.code)
                    assertTrue(page.contains(proof!!) && page.contains("t3-mcp-app-document"))
                    assertTrue(response.header("Content-Security-Policy").orEmpty().contains("sandbox"))
                }
                // Read any other way, the page does not give its proof away.
                http.newCall(Request.Builder().url(source).header("Sec-Fetch-Mode", "cors").header("Sec-Fetch-Dest", "empty").build()).execute().use { assertTrue(!it.body.string().contains(proof!!)) }
            } finally {
                socket.call("attachments.delete", buildJsonObject { put("attachmentId", id) })
            }

            // Refusals prove that the payloads were understood.
            val call = buildJsonObject { put("threadId", thread.id); put("itemId", "nothing"); put("name", "x") }
            assertEquals("McpAppRequestError", tag { socket.call("mcpApps.toolInfo", call) })
            assertEquals("McpAppRequestError", tag { socket.call("mcpApps.callTool", JsonObject(call + ("arguments" to JsonObject(emptyMap())))) })
            assertEquals("McpAppRequestError", tag { socket.call("mcpApps.readResource", buildJsonObject { put("threadId", thread.id); put("itemId", "nothing"); put("uri", "ui://x") }) })
            assertEquals("McpAppRequestError", tag { socket.call("mcpApps.updateModelContext", buildJsonObject { put("threadId", thread.id); put("itemId", "nothing"); put("conversationThreadId", thread.id) }) })
            assertEquals("AssetWorkspaceAssetNotFoundError", tag { sign(outputImageRef("e", thread.id, "nothing", 0).resource) })
            val missing = mediaTarget(dev.mako.vita.protocol.MdBlock.Media("no/such.png", "", dev.mako.vita.protocol.MdMediaKind.Image), "e", thread.id, shell.shell.projects[thread.projectId]!!.workspaceRoot)!!
            assertEquals("AssetWorkspaceAssetNotFoundError", tag { sign(missing.asset!!.resource) })
            socket.close()
        }
        scope.cancel()
    }
}
