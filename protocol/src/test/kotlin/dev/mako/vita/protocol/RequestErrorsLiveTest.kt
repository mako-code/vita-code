package dev.mako.vita.protocol

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Makes a real server turn requests down when VITA_TEST_URL and VITA_LIVE_CODE are set. It changes nothing there. */
class RequestErrorsLiveTest {
    @Test
    fun `refusals arrive as sentences`() = runBlocking {
        val url = System.getenv("VITA_TEST_URL")
        val code = System.getenv("VITA_LIVE_CODE")
        assumeTrue(url != null && code != null)
        val http = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = ClientIdentity("Vita refusal test", "0.0.1", false)
        val api = EnvironmentApi(http, url.toHttpUrl(), SoftwareDpopKey.generate())
        withTimeout(60_000) {
            val descriptor = api.descriptor()
            val credential = api.redeem(code, client, true)
            val socket = api.openSocket(http, credential, scope, descriptor.ackWindow)
            socket.awaitOpen()
            val shell = ShellReducer()
            socket.stream("orchestration.subscribeShell", buildJsonObject { put("requestCompletionMarker", true) }).first { shell.apply(it.obj()!!); shell.shell.live }
            val thread = shell.shell.threads.keys.first()
            suspend fun refusal(method: String, build: JsonObjectBuilder.() -> Unit): Pair<String?, String?> = try {
                socket.call(method, buildJsonObject(build))
                null to "taken"
            } catch (error: RpcException) {
                error.errorTag to error.message
            }
            assertEquals(
                "AssetWorkspaceAssetNotFoundError" to "not-there.png is no longer there.",
                refusal("assets.createUrl") { putJsonObject("resource") { put("_tag", "workspace-file"); put("threadId", thread); put("path", "pictures/not-there.png") } },
            )
            assertEquals(
                "AssetAttachmentNotFoundError" to "This attachment is no longer on the computer.",
                refusal("assets.createUrl") { putJsonObject("resource") { put("_tag", "attachment"); put("attachmentId", "no-such-attachment") } },
            )
            assertEquals(
                "OrchestrationV2StopWorkflowError" to "This workflow is no longer running.",
                refusal("orchestration.stopWorkflow") { put("threadId", thread); put("subagentId", "no-such-agent") },
            )
            assertEquals(
                "AgentFeedbackRequestError" to "This request no longer exists.",
                refusal("agentFeedback.answerRequest") { put("threadId", thread); put("turnItemId", "no-such-item"); put("answer", "decline") },
            )
            assertEquals(
                "PreviewSessionLookupError" to "This browser tab was closed.",
                refusal("preview.adjust") { put("threadId", thread); put("tabId", "no-such-tab"); put("hardReload", true) },
            )
            val missing = try {
                "taken: ${api.get("/api/orchestration/threads/no-such-thread", credential)}"
            } catch (error: HttpStatusException) {
                "${error.errorTag}: ${error.message}"
            }
            assertEquals("EnvironmentResourceNotFoundError: This thread no longer exists on the computer.", missing)
            socket.close()
        }
        scope.cancel()
    }
}
