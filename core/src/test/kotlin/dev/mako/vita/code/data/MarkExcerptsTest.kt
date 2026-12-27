package dev.mako.vita.code.data

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.pairingTarget
import java.io.File
import java.nio.file.Files
import java.security.Security
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Words of a conversation that are kept for its bookmarks go with the pairing they were read through. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MarkExcerptsTest {
    private val folder = Files.createTempDirectory("marks").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prefs by lazy { Prefs(File(folder, "prefs.json"), scope) }
    private val paired = mutableSetOf("mac/one", "mac/two", "mac/mini/one")
    private val marks by lazy { MarkExcerpts(prefs) { it in paired } }
    private val words = MarkWords("The cache was stale.", turn = "r1", asked = "Why?")
    private fun kept() = prefs[MarkExcerpts.All]

    @After fun end() { scope.cancel(); folder.deleteRecursively() }

    @Test fun `an excerpt is kept and forgotten by its message`() {
        marks.keep("mac/one", mapOf("a" to words, "b" to words), reads = true)
        marks.keep("mac/one", mapOf("a" to null), reads = true)
        assertEquals(mapOf("mac/one" to mapOf("b" to words)), kept())
        marks.keep("mac/one", mapOf("b" to null), reads = false)
        assertEquals("nothing empty stays behind", emptyMap<String, Any>(), kept())
    }

    @Test fun `nothing is kept without access or for a pairing that is gone`() {
        marks.keep("mac/one", mapOf("a" to words), reads = false)
        paired -= "mac/two"
        marks.keep("mac/two", mapOf("a" to words), reads = true)
        assertEquals(emptyMap<String, Any>(), kept())
    }

    @Test fun `a removed computer takes only its own excerpts along`() {
        for (pairing in paired) marks.keep(pairing, mapOf("a" to words), reads = true)
        marks.forget("mac")
        assertEquals(setOf("mac/mini/one"), kept().keys)
    }

    @Test fun `an earlier pairing with the same computer leaves nothing`() {
        for (pairing in paired) marks.keep(pairing, mapOf("a" to words), reads = true)
        marks.retain(setOf("mac/two"))
        assertEquals(setOf("mac/two"), kept().keys)
    }

    @Test fun `unpairing clears the excerpts though no chat is open`() = StandInMac().use { mac ->
        Security.addProvider(PhoneKeys)
        mac.pages["/oauth/token"] = { MockResponse(body = """{"access_token":"token","token_type":"DPoP","expires_in":3600}""") }
        for (use in listOf("rpc", "media")) mac.pages["/api/auth/websocket-ticket/$use"] = { MockResponse(body = """{"ticket":"ticket-$use"}""") }
        val graph = Graph(RuntimeEnvironment.getApplication(), scope)
        runBlocking {
            withTimeout(15_000) {
                graph.environments.whole.first { it }
                val host = graph.environments.pair(pairingTarget(mac.url, "ABCDEFGHJKLM"))
                val pairing = host.saved.pairing
                graph.marks.keep(pairing, mapOf("a" to words), reads = true)
                assertEquals(setOf(pairing), graph.prefs[MarkExcerpts.All].keys)
                graph.environments.remove(host.id)
                graph.prefs.flow(MarkExcerpts.All).first { it.isEmpty() }
                // The chat that was open can still tell of what it had loaded.
                graph.marks.keep(pairing, mapOf("a" to words), reads = true)
                assertEquals(emptyMap<String, Any>(), graph.prefs[MarkExcerpts.All])
            }
        }
    }
}
