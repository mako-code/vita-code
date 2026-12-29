package dev.mako.vita.code.live.browser

import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class SocksServerTest {
    private val machine = MockWebServer()
    private val http = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()
    private val troubles = CopyOnWriteArrayList<Pair<Int, TunnelTrouble>>()
    private val renewals = CopyOnWriteArrayList<Boolean>()

    /** A web server at port 80 and nothing anywhere else, as the tunnel shows them. */
    private val tunnel = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.queryParameter("port")) {
            "80" -> MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                private val seen = StringBuilder()
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    seen.append(bytes.utf8())
                    if (!seen.endsWith("\r\n\r\n")) return
                    val body = "x".repeat(300_000)
                    ("HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\n\r\n$body").chunked(7000).forEach { webSocket.send(it.encodeUtf8()) }
                    seen.setLength(0)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                }
            }).build()
            "81" -> MockResponse.Builder().code(404).addHeader("x-t3-tunnel-port-refused", "1").build()
            "82" -> MockResponse.Builder().code(403).addHeader("x-t3-tunnel-disabled", "1").build()
            "83" -> MockResponse.Builder().code(404).build()
            "84" -> MockResponse.Builder().code(401).build()
            else -> MockResponse.Builder().code(502).build()
        }
    }

    private fun server(own: (Int, Int) -> Boolean = { _, _ -> true }): SocksServer {
        machine.dispatcher = tunnel
        machine.start()
        return SocksServer(
            http, { port, renew -> renewals += renew; Request.Builder().url(machine.url("/api/preview/tunnel?port=$port")).build() }, own,
        ) { port, trouble -> troubles += port to trouble }
    }

    @After
    fun close() = machine.close()

    private fun fetch(server: SocksServer, url: String): String =
        http.newBuilder().proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", server.port))).build()
            .newCall(Request.Builder().url(url).build()).execute().use { it.body.string() }

    @Test
    fun `carries pages of the machine and nothing else`() = server().use { server ->
        repeat(3) { assertEquals(300_000, fetch(server, "http://localhost/").length) }
        assertEquals(300_000, fetch(server, "http://app.localhost/").length)
        assertThrows(java.io.IOException::class.java) { fetch(server, "http://example.com/") }
        assertThrows(java.io.IOException::class.java) { fetch(server, "http://10.0.0.1/") }
        assertTrue(troubles.isEmpty())
    }

    @Test
    fun `says why a port can't be reached`() = server().use { server ->
        for (port in 81..85) assertThrows(java.io.IOException::class.java) { fetch(server, "http://localhost:$port/") }
        assertEquals(
            listOf(81 to TunnelTrouble.Port, 82 to TunnelTrouble.Disabled, 83 to TunnelTrouble.Outdated, 84 to TunnelTrouble.Machine, 85 to TunnelTrouble.Machine),
            troubles.distinct(),
        )
        assertTrue(true in renewals)
    }

    @Test
    fun `speaks the older protocol too`() = server().use { server ->
        Socket("127.0.0.1", server.port).use { socket ->
            val out = socket.getOutputStream()
            out.write(byteArrayOf(4, 1, 0, 80, 0, 0, 0, 1, 0) + "localhost".toByteArray() + 0)
            assertEquals(listOf<Byte>(0, 90, 0, 0, 0, 0, 0, 0), socket.getInputStream().readNBytes(8).toList())
            out.write("GET / HTTP/1.1\r\n\r\n".toByteArray())
            assertEquals("HTTP/1.1 200 OK", String(socket.getInputStream().readNBytes(15)))
        }
    }

    @Test
    fun `knows loopback names`() {
        listOf("localhost", "a.localhost", "LOCALHOST.", "127.0.0.1", "127.9.9.9", "::1").forEach { assertTrue(it, SocksServer.isLoopbackName(it)) }
        listOf("localhost.evil.com", "127.0.0.1.nip.io", "0.0.0.0", "10.0.0.1", "", "127.1").forEach { assertFalse(it, SocksServer.isLoopbackName(it)) }
    }

    @Test
    fun `turns away connections of other processes`() {
        val library = System.getenv("VITA_LOOPBACK_LIB") ?: System.getenv("VITA_TERMINAL_LIB")
        assumeTrue(library != null)
        val previous = System.getProperty("vita.terminal.library")
        try {
            System.setProperty("vita.terminal.library", library)
            server(Loopback::ownsPeer).use { server ->
                assertEquals(300_000, fetch(server, "http://localhost/").length)
                val curl = ProcessBuilder("curl", "-s", "-m", "5", "--socks5-hostname", "127.0.0.1:${server.port}", "http://localhost/").start()
                var read = 0
                val reading = thread { read = curl.inputStream.readBytes().size }
                curl.waitFor()
                reading.join()
                assertEquals(0, read)
                assertTrue(curl.exitValue() != 0)
            }
        } finally {
            if (previous == null) System.clearProperty("vita.terminal.library")
            else System.setProperty("vita.terminal.library", previous)
        }
    }
}
