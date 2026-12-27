package dev.mako.vita.protocol

import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Runs against a real server when VITA_TEST_URL and VITA_TEST_CODE are set. */
class LiveServerTest {
    @Test
    fun `pairs, lists and holds a conversation`() = runBlocking {
        val url = System.getenv("VITA_TEST_URL")
        val code = System.getenv("VITA_TEST_CODE")
        assumeTrue(url != null && code != null)
        val http = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = ClientIdentity("Vita protocol test", "0.0.1", false)
        val api = EnvironmentApi(http, url.toHttpUrl(), SoftwareDpopKey.generate())
        withTimeout(60_000) {
            val descriptor = api.descriptor()
            assertEquals(OrchestrationProtocolVersion, descriptor.orchestrationProtocolVersion)
            var credential = api.redeem(code, client, descriptor.has("accessTokenRenewal"))
            assertTrue(credential is Credential.Dpop)
            credential = api.renew(credential as Credential.Dpop, client)
            val socket = api.openSocket(http, credential, scope, descriptor.ackWindow)
            socket.awaitOpen()

            val shell = ShellReducer()
            socket.stream("orchestration.subscribeShell", buildJsonObject {
                put("requestCompletionMarker", true)
                put("acceptShellDeltas", true)
            }).first { shell.apply(it.obj()!!); shell.shell.live }
            val project = shell.shell.projects.values.first { it.title.contains("demo", ignoreCase = true) }

            val threadId = UUID.randomUUID().toString()
            socket.call("orchestration.launchThread", buildJsonObject {
                put("commandId", UUID.randomUUID().toString())
                put("creationSource", "mobile")
                put("threadId", threadId)
                put("projectId", project.id)
                put("title", "Protocol check")
                put("modelSelection", buildJsonObject {
                    put("instanceId", "devReplay")
                    put("model", "showcase")
                })
                put("runtimeMode", "full-access")
                put("interactionMode", "default")
                put("workspaceStrategy", buildJsonObject { put("type", "root") })
                put("initialMessage", buildJsonObject {
                    put("text", "Show me what you can do")
                    put("attachments", JsonArray(emptyList()))
                })
            })
            var state = ThreadState()
            var deltas = 0
            socket.stream("orchestration.subscribeThread", buildJsonObject {
                put("threadId", threadId)
                put("requestCompletionMarker", true)
                put("acceptBoundedSnapshot", true)
                put("acceptTextDeltas", true)
            }).map {
                if (it.obj()!!["kind"].str() == "text-delta") deltas++
                state = state.reduce(it.obj()!!)
                state
            }.first { now -> now.live && now.runs.isNotEmpty() && now.runs.none { it.unfinished } }
            println("rows=${state.rows.size} kinds=${state.rows.groupingBy { it.item.type }.eachCount()} deltas=$deltas run=${state.runs.last().status}")
            assertEquals("completed", state.runs.last().status)
            assertTrue(state.rows.any { it.item.type == "assistant_message" && !it.item.text.isNullOrBlank() })
            socket.close()
        }
        scope.cancel()
    }
}
