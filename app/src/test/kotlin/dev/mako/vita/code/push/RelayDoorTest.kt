package dev.mako.vita.code.push

import dev.mako.vita.code.connect.RelayTrouble
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the answers of a relay, and of anything else at its address, are taken for. */
class RelayDoorTest {
    private val good = relayAt()
    private fun app(name: String = "dev.mako.vita.code", key: String = good.firebase!!.key) = """{"key":"${good.key}","project":"stand-in","sender":"123456789012","apps":{"$name":{"id":"${good.firebase!!.app}","key":"$key"}}}"""

    private val asked = java.util.concurrent.CopyOnWriteArrayList<RecordedRequest>()

    /** Asks a server that answers with these bodies by path, with [hello] to whoever tries the password, and 404 to all others. */
    private fun ask(pages: Map<String, Pair<Int, String>>, password: String = "", hello: Int = 200): RelayAnswer = MockWebServer().use { server ->
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked += request
                val (code, body) = pages[request.url.encodedPath] ?: if (request.method == "POST") hello to "{}" else (404 to "")
                return MockResponse.Builder().code(code).apply { if (code in 300..399) setHeader("Location", "/elsewhere") }.body(body).build()
            }
        }
        server.start()
        val address = server.url("/").toString().trimEnd('/')
        when (val answer = runBlocking { RelayDoor(OkHttpClient(), "dev.mako.vita.code").ask(address, password) }) {
            is RelayAnswer.Good -> RelayAnswer.Good(answer.relay.copy(address = if (answer.relay.address == address) good.address else "?"))
            is RelayAnswer.Bad -> answer
        }
    }

    @Test
    fun `a relay says its key and what names this app`() = assertEquals(RelayAnswer.Good(good), ask(mapOf("/v1/app" to (200 to app()))))

    @Test
    fun `the password is tried with a signed hello at a sealed address, and is nowhere to be read`() {
        val pages = mapOf("/v1/app" to (200 to app()))
        assertEquals(RelayAnswer.Good(good.copy(password = "a-password-of-ours")), ask(pages, "a-password-of-ours"))
        val hello = asked.single { it.method == "POST" }
        assertTrue(hello.url.encodedPath.startsWith("/v1/A") && hello.headers["webhook-signature"]!!.startsWith("v1,"))
        assertTrue(hello.body!!.utf8().startsWith("""{"type":"verification""""))
        assertTrue(asked.none { "a-password" in "${it.url} ${it.headers} ${it.body?.utf8()}" })
        for (status in listOf(410, 429)) {
            assertEquals(RelayAnswer.Bad(RelayTrouble.WrongPassword), ask(pages, "a-password-of-ours", status))
            assertEquals(RelayAnswer.Bad(RelayTrouble.NoPassword), ask(pages, "", status))
        }
        assertEquals("only the phone's clock is wrong", RelayAnswer.Good(good), ask(pages, "", 401))
        assertEquals(RelayAnswer.Bad(RelayTrouble.Unreachable), ask(pages, "", 503))
    }

    @Test
    fun `everything else is told apart`() {
        val old = 200 to """{"key":"${good.key}"}"""
        val expected = listOf(
            RelayTrouble.TooOld to mapOf("/v1/key" to old),
            RelayTrouble.NotReady to mapOf("/v1/app" to (200 to """{"key":"${good.key}","apps":{}}""")),
            RelayTrouble.NotReady to mapOf("/v1/app" to (200 to app("somebody.else"))),
            RelayTrouble.NotReady to mapOf("/v1/app" to (200 to app(key = "short"))),
            RelayTrouble.NotARelay to emptyMap(),
            RelayTrouble.NotARelay to mapOf("/v1/key" to (200 to """{"key":"AAAA"}""")),
            RelayTrouble.NotARelay to mapOf("/v1/app" to (200 to "<html>Sign in to this network</html>")),
            RelayTrouble.NotARelay to mapOf("/v1/app" to (200 to "[1]")),
            RelayTrouble.NotARelay to mapOf("/v1/app" to (200 to app() + " ".repeat(20_000))),
            RelayTrouble.NotARelay to mapOf("/v1/app" to (302 to ""), "/elsewhere" to (200 to app())),
            RelayTrouble.Unreachable to mapOf("/v1/app" to (503 to "")),
        )
        for ((trouble, pages) in expected) assertEquals("$pages".take(120), RelayAnswer.Bad(trouble), ask(pages))
        assertEquals(RelayAnswer.Bad(RelayTrouble.Unreachable), runBlocking { RelayDoor(OkHttpClient(), "dev.mako.vita.code").ask("http://127.0.0.1:1", "") })
    }
}
