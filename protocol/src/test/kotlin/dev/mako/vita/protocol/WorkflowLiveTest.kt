package dev.mako.vita.protocol

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Workflows, linked threads and speech against a real server, when VITA_TEST_URL and VITA_TEST_CODE are set. */
class WorkflowLiveTest {
    private suspend fun refusal(block: suspend () -> Unit): RpcException = try {
        block()
        throw AssertionError("The server answered")
    } catch (error: RpcException) {
        error
    }

    @Test
    fun `the server understands every request`() = runBlocking {
        val url = System.getenv("VITA_TEST_URL")
        val code = System.getenv("VITA_TEST_CODE")
        assumeTrue(url != null && code != null)
        val http = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = ClientIdentity("Vita workflow test", "0.0.1", false)
        val api = EnvironmentApi(http, url.toHttpUrl(), SoftwareDpopKey.generate())
        withTimeout(60_000) {
            val descriptor = api.descriptor()
            val credential = api.redeem(code, client, descriptor.has("accessTokenRenewal"))
            val socket = api.openSocket(http, credential, scope, descriptor.ackWindow)
            socket.awaitOpen()

            val frame = socket.stream("workflows.subscribe", buildJsonObject { put("changes", true) }).first().obj()!!
            val list = (null as WorkflowSnapshot?).applying(frame)
            println("workflows=${list.workflows.map { it.name }} runs=${list.runs.map { "${it.runId}:${it.status}" }} questions=${list.questions.size}")
            for (run in list.runs.take(5)) {
                val detail = WireJson.decodeFromJsonElement(WorkflowRunDetail.serializer(), socket.call("workflows.get", buildJsonObject { put("runId", run.runId) }))
                println("${run.runId}: ${workflowFeedOf(list.with(detail).groups().find(run.runId)!!, detail).size} rows")
            }
            println("get: " + refusal { socket.call("workflows.get", buildJsonObject { put("runId", "no-such-run") }) }.let { "${it.errorTag} ${it.message}" })
            println("answer: " + refusal { socket.call("workflows.answer", buildJsonObject { put("runId", "no-such-run"); put("name", "q"); put("choice", "Yes") }) }.let { "${it.errorTag} ${it.message}" })
            println("resume: " + refusal { socket.call("workflows.resume", buildJsonObject { put("runId", "no-such-run") }) }.message)
            println("cancel: " + refusal { socket.call("workflows.cancel", buildJsonObject { put("runId", "no-such-run") }) }.message)

            println("links: " + runCatching { socket.call("peerLinks.names", JsonObject(emptyMap())) })
            val read = refusal {
                socket.stream("peerLinks.subscribeThread", buildJsonObject {
                    put("environmentId", "no-such-machine")
                    put("threadId", "no-such-thread")
                    put("ifSnapshotMatches", null as String?)
                    put("acceptCompactTurnItems", true)
                    put("acceptDedupedBodies", true)
                    put("acceptTextDeltas", true)
                    put("acceptCompactItemBodies", true)
                }).first()
            }
            println("linked: ${read.errorTag} ${read.error} -> ${linkedFailure(read, "Mac", "Box")}")
            assertEquals("PeerLinkThreadReadError", read.errorTag)

            assertNotNull(api.get("/api/auth/session", credential).obj()?.get("sessionId").str())
            for (provider in listOf("local", "xai")) {
                val catalog = aloudCatalog(api.get("/api/voice/synthesis/$provider/models", credential))
                println("$provider: $catalog")
            }
            val spoken = api.post("/api/voice/synthesis/math", credential, aloudMathRequest(listOf(AloudFormula("\\frac{a}{b}", true), AloudFormula("x^2", false)), "en"))
            println("math: $spoken")
            assertEquals(2, spoken.obj()?.get("words").arr()?.size)
            try {
                api.post("/api/voice/synthesis/xai/stream", credential, aloudRequest("Hello there.", "", "", 1f, "auto", null))
                throw AssertionError("Speech without a key")
            } catch (error: HttpStatusException) {
                println("speech: ${error.status} ${error.body} -> ${aloudProblem(error.body.obj())}")
                assertTrue(aloudProblem(error.body.obj()) != null)
            }
            val gone = WireJson.decodeFromJsonElement(
                AloudTimings.serializer(),
                api.post("/api/voice/synthesis/timings", credential, buildJsonObject { put("token", "gone"); put("after", 0); put("levelsAfter", 0) }),
            )
            assertTrue(gone.done)
            socket.close()
        }
        scope.cancel()
    }
}
