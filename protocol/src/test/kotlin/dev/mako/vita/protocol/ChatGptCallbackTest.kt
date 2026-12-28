package dev.mako.vita.protocol

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.random.Random

class ChatGptCallbackTest {
    private val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    private val state = "c".repeat(32)

    /** A listener on a port the callback may use, held until it is closed. */
    private fun reserve(): ServerSocket {
        repeat(40) {
            runCatching { ServerSocket(Random.nextInt(49152, 65536), 1, loopback) }.onSuccess { return it }
        }
        error("No loopback port available")
    }
    private fun port(): Int = reserve().use { it.localPort }

    /**
     * Waits for a callback and returns once the browser would open. The callback binds the port itself, so another
     * process can take a free one first. Only that is tried again, on another port. Any other failure is the test's.
     */
    private suspend fun CoroutineScope.listen(
        message: String, context: CoroutineContext = EmptyCoroutineContext, first: ChatGptPage = page(port()), opened: () -> Unit = {},
    ): Pair<Int, Deferred<String?>> {
        var flow = first
        repeat(5) {
            val ready = CompletableDeferred<Boolean>()
            val response = async(context) {
                try {
                    flow.awaitCallback(message) { opened(); ready.complete(true) }
                } catch (error: BindException) {
                    if (!ready.complete(false)) throw error
                    null
                }
            }
            if (ready.await()) return flow.port to response
            response.await()
            flow = page(port())
        }
        error("Every free port was taken before the callback could use it")
    }

    private val path = "/auth/callback?state=$state&code=sample"
    private fun page(port: Int) = ChatGptPage.parse("https://auth.openai.com/api/accounts/authorize?response_type=code" +
        "&client_id=dynamic_agent_client&redirect_uri=http://127.0.0.1:$port/auth/callback" +
        "&state=$state&code_challenge_method=S256&code_challenge=${"x".repeat(43)}")!!

    private fun request(port: Int, address: String = path, host: String = "127.0.0.1:$port"): String =
        Socket(loopback, port).use { client ->
            client.soTimeout = 3_000
            client.getOutputStream().write("GET $address HTTP/1.1\r\nHost: $host\r\n\r\n".toByteArray())
            client.getInputStream().bufferedReader().readText()
        }

    @Test fun `wrong state, host and path do not consume the one correct callback and no secret is echoed`() = runBlocking {
        withTimeout(10_000) {
            val (port, response) = listen("Return to the app", Dispatchers.IO)
            val refused = mapOf(
                "another page" to request(port, "/favicon.ico"),
                "wrong path" to request(port, path.replace("/auth/callback", "/auth/other")),
                "wrong state" to request(port, path.replace("state=", "state=z")),
                "wrong host" to request(port, host = "other.test"),
            )
            for ((what, bad) in refused) {
                assertTrue(what, bad.startsWith("HTTP/1.1 400"))
                assertTrue(what, bad.contains("Cache-Control: no-store"))
                assertFalse(what, "sample" in bad)
                assertFalse(what, state in bad)
                assertEquals("$what has no body", "", bad.substringAfter("\r\n\r\n", "no end of headers"))
            }
            assertFalse(response.isCompleted)
            val ok = request(port)
            assertTrue(ok.startsWith("HTTP/1.1 200"))
            assertTrue(ok.endsWith("Return to the app"))
            assertTrue(ok.contains("Cache-Control: no-store"))
            assertFalse("sample" in ok)
            assertFalse(state in ok)
            assertEquals("http://127.0.0.1:$port$path", response.await())
            assertTrue(runCatching { request(port) }.isFailure)
            // A listener left open would also fail that request, but only by never answering it.
            ServerSocket(port, 1, loopback).close()
        }
    }

    @Test fun `another listener prevents browser launch and cancellation releases the reserved port`() = runBlocking {
        withTimeout(6_000) {
            var launches = 0
            val flow = reserve().use { other ->
                page(other.localPort).also { taken ->
                    assertTrue(runCatching { taken.awaitCallback("Done") { launches++ } }.exceptionOrNull() is BindException)
                    assertEquals(0, launches)
                }
            }
            val (port, job) = listen("Done", first = flow) { launches++ }
            assertEquals(1, launches)
            job.cancelAndJoin()
            ServerSocket(port, 1, loopback).close()
            assertTrue(runCatching { page(1234).awaitCallback("Done") { launches++ } }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(1, launches)
        }
    }
}
