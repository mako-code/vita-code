package dev.mako.vita.protocol

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.random.Random

class ChatGptCallbackTest {
    private val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    private fun port(): Int {
        repeat(40) {
            val value = Random.nextInt(49152, 65536)
            runCatching { ServerSocket(value, 1, loopback).close() }.onSuccess { return value }
        }
        error("No loopback port available")
    }
    private val path = "/auth/callback?state=${"c".repeat(32)}&code=sample"
    private fun page(port: Int) = ChatGptPage.parse("https://auth.openai.com/api/accounts/authorize?response_type=code" +
        "&client_id=dynamic_agent_client&redirect_uri=http://127.0.0.1:$port/auth/callback" +
        "&state=${"c".repeat(32)}&code_challenge_method=S256&code_challenge=${"x".repeat(43)}")!!

    private fun request(port: Int, address: String = path, host: String = "127.0.0.1:$port"): String =
        Socket(loopback, port).use { client ->
            client.soTimeout = 3_000
            client.getOutputStream().write("GET $address HTTP/1.1\r\nHost: $host\r\n\r\n".toByteArray())
            client.getInputStream().bufferedReader().readText()
        }

    @Test fun `wrong state, host and path do not consume the one correct callback and no secret is echoed`() = runBlocking {
        withTimeout(10_000) {
            val port = port()
            val ready = CompletableDeferred<Unit>()
            val response = async(Dispatchers.IO) { page(port).awaitCallback("Return to the app") { ready.complete(Unit) } }
            ready.await()
            for (bad in listOf(request(port, "/favicon.ico"), request(port, path.replace("state=", "state=z")), request(port, host = "other.test"))) {
                assertTrue(bad.startsWith("HTTP/1.1 400"))
            }
            val ok = request(port)
            assertTrue(ok.startsWith("HTTP/1.1 200"))
            assertTrue(ok.endsWith("Return to the app"))
            assertTrue(ok.contains("Cache-Control: no-store"))
            assertFalse("sample" in ok)
            assertEquals("http://127.0.0.1:$port$path", response.await())
            assertTrue(runCatching { request(port) }.isFailure)
        }
    }

    @Test fun `another listener prevents browser launch and cancellation releases the reserved port`() = runBlocking {
        withTimeout(6_000) {
            val port = port()
            val flow = page(port)
            var launches = 0
            ServerSocket(port, 1, loopback).use {
                assertTrue(runCatching { flow.awaitCallback("Done") { launches++ } }.isFailure)
                assertEquals(0, launches)
            }
            val opened = CompletableDeferred<Unit>()
            val job = async { flow.awaitCallback("Done") { launches++; opened.complete(Unit) } }
            opened.await()
            assertEquals(1, launches)
            job.cancelAndJoin()
            ServerSocket(port, 1, loopback).close()
            assertTrue(runCatching { page(1234).awaitCallback("Done") { launches++ } }.isFailure)
            assertEquals(1, launches)
        }
    }
}
