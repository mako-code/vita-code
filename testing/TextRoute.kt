package dev.mako.vita.code.testing

import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.RecordedRequest
import okio.BufferedSink

/**
 * Plays `POST /api/voice/post-process`, on which a computer writes a text without a thread. Like the real one it holds
 * to its limits, gives back what it got when nothing was written, and ends its writer when whoever asked hangs up.
 */
class TextRoute {
    class Asked(val instructions: String, val material: String) {
        /** Whoever asked hung up before there was an answer, and the writer was ended. */
        @Volatile var ended = false
        @Volatile var answered = false
    }

    val asked = CopyOnWriteArrayList<Asked>()

    /** Writes the answer, for as long as it likes. An empty one is one that said nothing. */
    @Volatile var writes: (Asked) -> String = { "Fine." }

    /** What the next requests are refused with: status and the reason, if it gives one. */
    val refusals = CopyOnWriteArrayList<Pair<Int, String?>>()

    private val now = AtomicInteger()
    private val peak = AtomicInteger()

    /** The most that were being written at the same moment. */
    val most: Int get() = peak.get()

    fun answer(request: RecordedRequest): MockResponse {
        val body = WireJson.parseToJsonElement(request.body!!.utf8()) as JsonObject
        val prompt = body["options"].obj()!!["speechPostProcessingPrompt"].obj()!!
        val one = Asked(prompt["customInstructions"].str()!!, body["transcript"].str()!!)
        check(prompt["mode"].str() == "custom" && one.instructions.length <= 10_000 && one.material.length <= 100_000 && body["draft"].obj()?.get("selection") != null) { "The server would not take $body" }
        asked += one
        refusals.removeFirstOrNull()?.let { (status, why) ->
            val said = if (status == 500) JsonObject(mapOf("_tag" to JsonPrimitive("EnvironmentInternalError"), "code" to JsonPrimitive("internal_error"), "reason" to JsonPrimitive("internal_error"), "traceId" to JsonPrimitive("t")) + why?.let { mapOf("detail" to JsonPrimitive(it)) }.orEmpty()) else JsonObject(emptyMap())
            return MockResponse.Builder().code(status).setHeader("Content-Type", "application/json").body(said.toString()).build()
        }
        return MockResponse.Builder().code(200).setHeader("Content-Type", "application/json").body(Slow(one)).removeHeader("Content-Length").setHeader("Transfer-Encoding", "chunked").setHeader("Connection", "close").onResponseEnd(mockwebserver3.SocketEffect.ShutdownConnection).build()
    }

    /** Sends blanks, which JSON allows, until the answer is there. That is how a test server notices that nobody listens any more. */
    private inner class Slow(private val one: Asked) : MockResponseBody {
        override val contentLength = -1L

        override fun writeTo(sink: BufferedSink) {
            peak.accumulateAndGet(now.incrementAndGet(), ::maxOf)
            val work = FutureTask { writes(one) }
            val writer = Thread(work).apply { isDaemon = true; start() }
            fun chunk(text: String) { val bytes = text.encodeToByteArray(); sink.writeUtf8("${bytes.size.toString(16)}\r\n").write(bytes).writeUtf8("\r\n").flush() }
            try {
                var said: String? = null
                while (said == null) said = try { work.get(20, TimeUnit.MILLISECONDS) } catch (_: TimeoutException) { chunk(" "); null }
                chunk(JsonObject(mapOf("text" to JsonPrimitive(said.trim().ifEmpty { one.material }))).toString())
                sink.writeUtf8("0\r\n\r\n").flush()
                one.answered = true
            } catch (gone: IOException) {
                one.ended = true
                writer.interrupt()
                throw gone
            } finally {
                now.decrementAndGet()
            }
        }
    }
}
