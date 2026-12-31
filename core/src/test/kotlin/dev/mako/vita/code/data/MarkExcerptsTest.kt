package dev.mako.vita.code.data

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.pairingTarget
import java.io.File
import java.nio.file.Files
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    private val marks by lazy { MarkExcerpts(prefs, File(folder, "bookmarks"), scope) { it in paired } }
    private val words = MarkWords("The cache was stale.", turn = "r1", asked = "Why?")
    private fun kept() = prefs[MarkExcerpts.All]

    @After fun end() { scope.cancel(); folder.deleteRecursively() }

    @Test fun `length prefixed keys are reversible and malformed keys do not open a different chat`() {
        assertEquals("a:b" to "c:d", bookmarkParts("3:a:b:c:d"))
        assertEquals("a" to "b:c:d", bookmarkParts("1:a:b:c:d"))
        assertEquals("🌲:木" to "🌙", bookmarkParts(bookmarkKey("🌲:木", "🌙")))
        for (invalid in listOf("", "t:m", "1:a", "1:a:", "1:ab:m", "01:a:m", "0::m", "-1:a:m", "2147483647:a:m")) {
            assertNull(invalid, bookmarkParts(invalid))
        }
    }

    @Test fun `a deleted chat takes only its own bookmarks with it`() {
        val a = bookmarkKey("a", "b:c")
        val b = bookmarkKey("a:b", "c")
        prefs[bookmarkIds("mac", "a")] = listOf("b:c")
        for (owner in paired) marks.keep(owner, mapOf(a to words, b to words), reads = true)
        marks.forgetThread("mac", "a")
        assertEquals(emptyList<String>(), prefs[bookmarkIds("mac", "a")])
        assertEquals(setOf(b), kept().getValue("mac/one").keys)
        assertEquals(setOf(a, b), kept().getValue("mac/mini/one").keys)
    }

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

    @Test fun `only the current pairing can repopulate its per-chat bookmarks`() {
        val ids = bookmarkIds("mac", "guides")
        prefs[ids] = listOf("earlier", "same", "later")
        marks.keep("mac/one", listOf("earlier", "same").associate { bookmarkKey("guides", it) to words }, reads = true)
        marks.keep("mac/two", listOf("same", "later").associate { bookmarkKey("guides", it) to words }, reads = true)
        marks.retain(setOf("mac/two"))
        assertEquals(listOf("same", "later"), prefs[ids])
        marks.forget("mac")
        assertEquals(emptyList<String>(), prefs[ids])
    }

    @Test fun `the full text survives reopening and goes away on deletion or unpairing without an open chat`() = StandInMac().use { mac ->
        PhoneKeys.install()
        mac.pages["/oauth/token"] = { MockResponse(body = """{"access_token":"token","token_type":"DPoP","expires_in":3600}""") }
        for (use in listOf("rpc", "media")) mac.pages["/api/auth/websocket-ticket/$use"] = { MockResponse(body = """{"ticket":"ticket-$use"}""") }
        val graph = Graph(RuntimeEnvironment.getApplication(), scope)
        runBlocking {
            withTimeout(15_000) {
                graph.environments.whole.first { it }
                val host = graph.environments.pair(pairingTarget(mac.url, "ABCDEFGHJKLM"))
                val pairing = host.saved.pairing
                val body = "Intro. ".repeat(120) + "The last line."
                val copy = words.copy(fullText = body)
                val directory = File(graph.context.filesDir, "bookmarks")
                graph.marks.set(host, "a:b", "c", copy)
                graph.marks.set(host, "a", "b:c", words)
                assertNull(graph.marks.read(host, "a", "b:c"))
                graph.marks.refresh(host, "a", mapOf("b:c" to copy.copy(fullText = "Other $body")))
                assertEquals("Other $body", graph.marks.read(host, "a", "b:c"))
                assertFalse(graph.prefs.only(MarkExcerpts.All).toString().contains("The last line"))
                val reopened = MarkExcerpts(graph.prefs, directory, scope) { it == pairing }
                assertEquals(body, reopened.read(host, "a:b", "c"))
                graph.marks.forgetThread(host.id, "a")
                graph.marks.refresh(host, "a", mapOf("b:c" to copy))
                assertNull(graph.marks.read(host, "a", "b:c"))
                assertEquals(body, graph.marks.read(host, "a:b", "c"))
                assertEquals(1, directory.listFiles()!!.size)
                assertEquals(setOf(pairing), graph.prefs[MarkExcerpts.All].keys)
                graph.environments.remove(host.id)
                graph.prefs.flow(MarkExcerpts.All).first { it.isEmpty() }
                // The chat that was open can still tell of what it had loaded.
                graph.marks.set(host, "a:b", "c", copy)
                assertNull(graph.marks.read(host, "a:b", "c"))
                assertTrue(directory.listFiles()!!.isEmpty())
                assertEquals(emptyMap<String, Any>(), graph.prefs[MarkExcerpts.All])
            }
        }
    }
}
