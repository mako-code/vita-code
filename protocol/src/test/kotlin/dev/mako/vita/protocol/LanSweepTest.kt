package dev.mako.vita.protocol

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanSweepTest {
    private val http = OkHttpClient.Builder().forStrangers().build()

    @Test
    fun `a home network is asked whole, nearest first, without this phone and the two that are nobody`() {
        val hosts = lanHosts("192.168.1.20", 24)
        assertEquals(253, hosts.size)
        assertEquals(setOf("192.168.1.19", "192.168.1.21"), hosts.take(2).toSet())
        for (nobody in listOf("192.168.1.0", "192.168.1.20", "192.168.1.255")) assertFalse(nobody, nobody in hosts)
        assertTrue("192.168.1.1" in hosts && "192.168.1.254" in hosts)
    }

    @Test
    fun `small networks`() {
        assertEquals(listOf("10.0.0.1"), lanHosts("10.0.0.2", 30))
        assertEquals(listOf("10.0.0.3"), lanHosts("10.0.0.2", 31))
        assertEquals(emptyList<String>(), lanHosts("10.0.0.2", 32))
        assertEquals(5, lanHosts("10.0.0.9", 29).size)
    }

    @Test
    fun `a large network is asked only around this phone`() {
        assertEquals(1_021, lanHosts("10.0.5.7", 22).size)
        val part = lanHosts("10.20.5.7", 8)
        assertEquals(1_023, part.size)
        assertTrue("these are ordinary addresses there", "10.20.4.0" in part && "10.20.7.255" in part)
        assertTrue(part.all { it.startsWith("10.20.4.") || it.startsWith("10.20.5.") || it.startsWith("10.20.6.") || it.startsWith("10.20.7.") })
        assertFalse("10.0.0.0 is the network itself", "10.0.0.0" in lanHosts("10.0.0.9", 8))
        assertFalse("10.255.255.255" in lanHosts("10.255.255.9", 8))
        assertEquals("at the upper edge only its broadcast address is left out", 1_022, lanHosts("192.168.255.1", 16).size)
    }

    @Test
    fun `what is no address has no network`() {
        for (own in listOf("", "fe80::1", "10.0.0", "10.0.0.256", "a.b.c.d")) assertEquals(own, emptyList<String>(), lanHosts(own, 24))
        assertEquals(emptyList<String>(), lanHosts("10.0.0.1", -1))
        assertEquals(emptyList<String>(), lanHosts("10.0.0.1", 33))
    }

    private fun answer(label: String = "Studio Mac", id: String = "env", more: String = "") =
        """{"environmentId":"$id","label":"$label","platform":{"os":"darwin","arch":"arm64","machine":"mac-mini"},"serverVersion":"2.6.2","orchestrationProtocolVersion":2,"capabilities":{"connectionProbe":true}$more}"""

    @Test
    fun `only a plain T3 answer counts`() {
        val read = readLanDescriptor(answer(more = ""","somethingNew":[1]"""))!!
        assertEquals("Studio Mac", read.label)
        assertEquals("mac-mini", read.platform.machine)
        val bad = listOf(
            "", "null", "[]", "42", "<html></html>", "{", "{}", """{"environmentId":"x"}""", answer(id = " "), answer(id = "x".repeat(201)), answer(label = "  "),
            answer().replace("\"2.6.2\"", "\"\""), answer().replace("""{"connectionProbe":true}""", "true"), answer().replace("\"label\":\"Studio Mac\"", "\"label\":{}"),
        )
        for (text in bad) assertNull(text, readLanDescriptor(text))
    }

    @Test
    fun `a name can not hide or reorder what it says, or fill the page`() {
        assertEquals("Work Mac", readLanDescriptor(answer("\\u202eWork\\u200b\\n\\n Mac\\u2066"))!!.label)
        assertEquals(60, readLanDescriptor(answer("x".repeat(5_000)))!!.label.length)
    }

    @Test
    fun `strangers are asked once, followed nowhere and told nothing`() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val asked = "/.well-known/t3/environment"
            suspend fun ask(response: MockResponse) = response.let { server.enqueue(it); askLan(http, "127.0.0.1", server.port) }
            assertEquals("http://127.0.0.1:${server.port}/".toHttpUrl(), ask(MockResponse(body = answer()))!!.address)
            val request = server.takeRequest()
            assertEquals(asked, request.url.encodedPath)
            assertEquals(setOf("host", "connection", "accept-encoding", "user-agent", "accept", "cache-control"), request.headers.names().map { it.lowercase() }.toSet())
            assertTrue(request.headers["User-Agent"]!!.startsWith("okhttp/"))
            assertNull(ask(MockResponse(code = 302, headers = okhttp3.Headers.headersOf("Location", "http://127.0.0.1:${server.port}/other"))))
            assertNull(ask(MockResponse(code = 404)))
            assertNull(ask(MockResponse(body = answer(more = ""","filler":"${"x".repeat(70_000)}""""))))
            assertEquals(4, server.requestCount)
        }
        assertNull("nobody there", askLan(http, "127.0.0.1", 9))
    }

    @Test
    fun `finds the test server among silent addresses`() = runBlocking {
        val target = System.getenv("VITA_TEST_URL")?.toHttpUrl()
        val local = if (target == null) MockWebServer().apply {
            repeat(2) { enqueue(MockResponse(body = answer())) }
            start(java.net.InetAddress.getByName("127.0.0.1"), 0)
        } else null
        local.use {
            val url = target ?: "http://127.0.0.1:${checkNotNull(it).port}".toHttpUrl()
            val started = System.nanoTime()
            val found = sweepLan(http, listOf("127.0.0.2", "127.0.0.3", url.host, "127.0.0.4"), url.port).toList()
            assertEquals(listOf(url.host), found.map { it.address.host })
            assertNotNull(found.single().descriptor.platform.machine)
            assertTrue("the silent ones don't hold it up", TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started) < 6)
            assertEquals(found.single().descriptor.environmentId, sweepLan(http, listOf(url.host), url.port).first().descriptor.environmentId)
        }
    }
}
