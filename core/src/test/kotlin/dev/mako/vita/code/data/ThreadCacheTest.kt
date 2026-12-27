package dev.mako.vita.code.data

import android.app.Application
import android.content.ContextWrapper
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TimelineRow
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.placeIn
import dev.mako.vita.protocol.saveTo
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ThreadCacheTest {
    private fun state(sequence: Long) = ThreadState(sequence = sequence, rows = List(300) { TimelineRow(it.toLong(), "local", "t", "i$it", TurnItem("i$it", "assistant_message", "t", ordinal = it.toLong(), status = "completed", updatedAt = 0, text = "words $it ".repeat(20))) })

    @Test
    fun `a pending save or eviction belongs to the chat before restoration`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val cache = ThreadCache(app)
        LogComputer().use { mac ->
            mac.write("a", "One")
            LogPhone(mac, app.cacheDir).use { phone ->
                val host = phone.connection
                host.start()
                phone.until("list") { phone.titles()["a"] == "One" }
                val earlier = ThreadRead(host, "a")
                val other = ThreadRead(host, "b")
                val state = ThreadState(sequence = 1)
                cache.save(earlier, state)
                assertEquals(1L, cache.load(host.id, "a")?.sequence)
                mac.delete("a")
                mac.write("a", "Two")
                phone.until("restoration") { phone.titles()["a"] == "Two" }
                assertFalse(earlier.current())
                assertTrue(other.current())
                cache.save(ThreadRead(host, "a"), state.copy(sequence = 2))
                cache.save(earlier, state)
                cache.delete(host.id, "a", earlier::current)
                assertEquals(2L, cache.load(host.id, "a")?.sequence)
            }
        }
    }

    @Test
    fun `opening an old copy keeps it in the archive and a lost file needs rewriting`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val cache = ThreadCache(app)
        val directory = File(app.filesDir, "threads")
        LogComputer().use { mac ->
            LogPhone(mac, app.cacheDir).use { phone ->
                val read = ThreadRead(phone.connection, "a")
                val id = read.connection.id
                val copy = ThreadState(sequence = 1)
                assertTrue(cache.save(read, copy))
                val file = directory.listFiles()!!.single { it.name.endsWith("-a") }
                assertTrue(file.setLastModified(1_000))
                repeat(99) { i ->
                    File(directory, "old-$i").apply {
                        writeText("earlier")
                        assertTrue(setLastModified(2_000L + i))
                    }
                }
                cache.opened(id, "a")
                try {
                    cache.save("mac", "other", copy)
                    assertTrue(file.isFile)
                    assertTrue(cache.retain(read))
                } finally {
                    cache.closed(id, "a")
                }
                cache.save("mac", "new", copy)
                assertEquals(1L, cache.load(id, "a")?.sequence)
                assertTrue(file.delete())
                assertFalse(cache.retain(read))
                // AtomicFile can log a failed final rename and return normally.
                File(file, "inside").mkdirs()
                assertFalse(cache.save(read, copy))
                assertTrue(file.deleteRecursively())
                assertTrue(cache.save(read, copy))
                assertEquals(1L, cache.load(id, "a")?.sequence)
            }
        }
    }

    @Test
    fun `two who save the same thread at once leave a whole file`() = runBlocking {
        val cache = ThreadCache(RuntimeEnvironment.getApplication())
        ShadowLog.clear()
        List(24) { at -> async(Dispatchers.Default) { cache.save("mac", "same", state(at.toLong())) } }.awaitAll()
        val trouble = ShadowLog.getLogs().filter { it.tag == "AtomicFile" }.map { it.msg }
        assertTrue("$trouble", trouble.isEmpty())
        assertEquals(300, cache.load("mac", "same")!!.rows.size)
        assertTrue(File(RuntimeEnvironment.getApplication().filesDir, "threads").list()!!.none { it.endsWith(".new") })
        // The last one asked is the one that stays.
        cache.save("mac", "same", state(99))
        assertEquals(99L, cache.load("mac", "same")!!.sequence)
    }

    @Test
    fun `a long thread keeps only its newest part and is read anew`() = runBlocking {
        val items = List(4_000) { TurnItem("i$it", "assistant_message", "t", ordinal = it.toLong(), status = "completed", updatedAt = 0, text = "words $it ".repeat(20)) }
        val whole = ThreadState(sequence = 7, items = items, rows = items.map { TimelineRow(it.ordinal, "local", "t", it.id, it) }, historyCursor = "older", partial = true)
        val cache = ThreadCache(RuntimeEnvironment.getApplication())
        cache.save("mac", "long", whole)
        val kept = cache.load("mac", "long")!!
        assertEquals((3_700..3_999).map { "i$it" }, kept.rows.map { it.sourceItemId })
        assertEquals(300, kept.items.size)
        // It does not go on from here, since what lies before it is missing. Until it is read anew it is shown, also offline.
        assertNull(kept.placeIn(null))
        assertEquals(7L, kept.sequence)
        assertNull(kept.historyCursor)
    }

    @Test
    fun `what a phone kept before is read, and a damaged file costs only its own thread`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val cache = ThreadCache(app)
        val folder = File(app.filesDir, "threads")
        suspend fun put(thread: String, bytes: ByteArray) {
            cache.save("mac", thread, state(1))
            folder.listFiles()!!.single { it.name.endsWith("-$thread") }.writeBytes(bytes)
        }
        fun packed(text: String) = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()
        // As 0.6.1 wrote them: whole, and the newest part of a long one without its place.
        put("whole", packed(WireJson.encodeToString(ThreadState.serializer(), state(41))))
        put("part", packed(WireJson.encodeToString(ThreadState.serializer(), state(-1))))
        put("cut", packed(WireJson.encodeToString(ThreadState.serializer(), state(5))).copyOf(300))
        put("empty", ByteArray(0))
        put("strange", packed("""{"saved":9}"""))
        assertEquals(state(41), cache.load("mac", "whole"))
        val part = cache.load("mac", "part")!!
        assertTrue("shown offline", part.sequence >= 0 && part.rows.size == 300)
        assertNull("and read anew", part.placeIn(null))
        for (thread in listOf("cut", "empty", "strange")) {
            assertNull(thread, cache.load("mac", thread))
            cache.save("mac", thread, state(6))
            assertEquals("$thread is kept again", 6L, cache.load("mac", thread)!!.sequence)
        }
    }

    @Test
    fun `a phone without space goes on without a copy`() = runBlocking {
        val cache = ThreadCache(RuntimeEnvironment.getApplication())
        val folder = File(RuntimeEnvironment.getApplication().filesDir, "threads")
        folder.deleteRecursively()
        folder.writeText("no folder can be made here")
        cache.save("mac", "t", state(1))
        assertNull(cache.load("mac", "t"))
        assertTrue(folder.delete())
    }

    @Test
    fun `forgetting a computer does not race with a save`() = runBlocking {
        val cache = ThreadCache(RuntimeEnvironment.getApplication())
        cache.save("other", "a", state(1))
        val saves = launch(Dispatchers.Default) { repeat(10) { cache.save("mac", "t$it", state(1)) } }
        cache.deleteAll("mac")
        saves.join()
        cache.deleteAll("mac")
        assertNull(cache.load("mac", "t0"))
        assertNotNull(cache.load("other", "a"))
    }

    @Test
    fun `windows of one installation share a lock but a different installation never inherits its files`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val second = object : ContextWrapper(app) {
            override fun getApplicationContext() = this
            override fun getFilesDir() = File(app.filesDir, "other")
        }
        val cache = ThreadCache.of(app)
        cache.save("mac", "shared", state(2))
        assertSame(cache, ThreadCache.of(ContextWrapper(app)))
        assertNull(ThreadCache.of(second).load("mac", "shared"))
    }

    @Test
    fun `changing computers or paths cannot open or delete the other conversation`() = runBlocking {
        val cache = ThreadCache(RuntimeEnvironment.getApplication())
        val tail = "a".repeat(140)
        val paths = listOf("team/A", "team_A", "a.λ", "a.中", "1$tail", "2$tail")
        paths.forEachIndexed { at, path -> cache.save("mac", path, state(at.toLong())) }
        paths.forEachIndexed { at, path -> assertEquals(path, at.toLong(), cache.load("mac", path)?.sequence) }
        cache.delete("mac", paths.first())
        assertNull(cache.load("mac", paths.first()))
        assertEquals(1L, cache.load("mac", "team_A")?.sequence)
        cache.opened("mac", "team/A")
        assertFalse(cache.isOpen("mac/team", "A"))
        cache.closed("mac", "team/A")
        assertFalse(cache.isOpen("mac", "team/A"))
    }

    @Test
    fun `computers with the same old file prefix have independent copies`() = runBlocking {
        val cache = ThreadCache(RuntimeEnvironment.getApplication())
        val first = "computer-Aa"
        val other = "computer-BB"
        assertEquals(first.hashCode(), other.hashCode())
        cache.save(first, "one", state(1))
        assertNull(cache.load(other, "one"))
        cache.save(other, "one", state(8))
        assertEquals(1L, cache.load(first, "one")?.sequence)
        cache.deleteAll(first)
        assertNull(cache.load(first, "one"))
        assertEquals(8L, cache.load(other, "one")?.sequence)
    }

    @Test
    fun `upgrade reads a verified old copy once and leaves an ambiguous one alone`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val cache = ThreadCache(app)
        val shells = File(app.filesDir, "shells").also { it.mkdirs() }
        val first = "computer-Aa"
        val other = "computer-BB"
        fun shell(id: String) = File(shells, "$id.json").apply { writeText("{}") }
        shell(first)
        val folder = File(app.filesDir, "threads")
        val kept = File(folder, "${Integer.toHexString(first.hashCode())}-notes_one")
        val old = state(4).copy(thread = buildJsonObject { put("id", "notes/one") })
        kept.outputStream().use { old.saveTo(it) }
        assertNull(cache.load(first, "notes_one"))
        assertNull(cache.load(other, "notes/one"))
        val conflict = shell(other)
        assertNull(cache.load(first, "notes/one"))
        assertTrue(cache.savedAmong(first, setOf("notes/one")).isEmpty())
        assertTrue(conflict.delete())
        assertEquals(setOf("notes/one"), cache.savedAmong(first, setOf("notes/one")).keys)
        assertEquals(4L, cache.load(first, "notes/one")?.sequence)
        assertFalse("a single offline copy remains", kept.exists())
        assertTrue(cache.savedAt(first, "notes/one") > 0)
        cache.deleteAll(first)
        assertNull(cache.load(first, "notes/one"))
    }

    @Test
    fun `a full phone archive evicts the oldest entry after the new copy is complete`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val cache = ThreadCache(app)
        val folder = File(app.filesDir, "threads")
        // The archive can already exceed its current limit after an upgrade.
        repeat(103) { index ->
            val file = File(folder, "old-$index")
            file.writeText("a former copy")
            assertTrue(file.setLastModified(1_000L * (index + 1)))
        }
        cache.save("mac", "one", state(11))
        assertEquals(100, folder.list()!!.size)
        assertFalse(File(folder, "old-3").exists())
        assertTrue(File(folder, "old-4").exists())
        cache.save("mac", "two", state(12))
        assertEquals(100, folder.list()!!.size)
        assertFalse(File(folder, "old-4").exists())
        assertEquals(11L, cache.load("mac", "one")?.sequence)
        assertEquals(12L, cache.load("mac", "two")?.sequence)
    }

    @Test
    fun `opening Gallery visits the saved chats without walking the entire list`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val cache = ThreadCache(app)
        val ids = (0 until 10_000).mapTo(HashSet()) { "chat-$it" }
        val visible = object : Set<String> by ids {
            override fun iterator(): Iterator<String> = error("ordinary ids only need a membership check")
        }
        cache.save("studio", "chat-9000", state(2))
        cache.save("studio", "archived", state(3))
        cache.save("other", "chat-1", state(4))
        val expected = mapOf("chat-9000" to cache.savedAt("studio", "chat-9000"))
        assertEquals(expected, cache.savedAmong("studio", visible))
        assertTrue(cache.savedAmong("unknown", visible).isEmpty())
    }

    @Test
    fun `the gallery includes long and escaped ids and leaves out unfinished writes`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val cache = ThreadCache(app)
        val ids = setOf("notes", "notes/one", "notes?one", "tree-".repeat(45))
        for (id in ids) cache.save("studio", id, state(4))
        val entry = File(app.filesDir, "threads").listFiles()!!.single { it.name.endsWith("-notes") }
        File(entry.parent, entry.name + ".new").writeText("in progress")
        assertEquals(ids.associateWith { cache.savedAt("studio", it) }, cache.savedAmong("studio", ids + "notes.new"))
    }
}
