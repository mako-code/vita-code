package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ShellReducer
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.str
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** When the saved list is written, and when it is left alone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ShellCacheTest {
    private val folder = Files.createTempDirectory("lists").toFile()
    private val file = File(folder, "mac.json")
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Default)
    private val cache = ShellCache(folder, scope)
    private val list = ShellReducer()

    @After
    fun close() {
        scope.cancel()
        folder.deleteRecursively()
    }

    private fun say(item: String) { list.apply(json(item)) }
    private fun waiting(): List<Job> = job.children.toList()

    /** The app is left, and whatever waits to be written is. */
    private suspend fun leave() {
        val jobs = waiting()
        cache.saveNow("mac")
        withTimeout(10_000) { jobs.joinAll() }
    }

    /** A list that was read from the disk. The file is then marked, so that any writing shows. */
    private suspend fun begin() {
        file.writeText("""{"snapshotSequence":5,"projects":[{"id":"p","title":"P","workspaceRoot":"/p","createdAt":"${StandInMac.Then}"}],"threads":[${StandInMac.row("a")}]}""")
        assertTrue(cache.load("mac", list))
        file.writeText(Untouched)
    }

    private fun reconnect() {
        list.markStale()
        list.ask("1")
        say("""{"kind":"synchronized"}""")
        cache.save("mac", list, decided = list.decided())
    }

    @Test
    fun `a computer that comes back with nothing new costs no writing`() = runBlocking(Dispatchers.Default) {
        begin()
        repeat(3) { reconnect() }
        assertEquals("nothing waits", 0, waiting().size)
        leave()
        assertEquals(Untouched, file.readText())
        // The same after it was written here and not read.
        say("""{"kind":"cursor","sequence":6}""")
        cache.save("mac", list)
        leave()
        file.writeText(Untouched)
        reconnect()
        leave()
        assertEquals(Untouched, file.readText())
    }

    @Test
    fun `a new place alone is written when the app is left`() = runBlocking(Dispatchers.Default) {
        begin()
        say("""{"kind":"cursor","sequence":6}""")
        cache.save("mac", list, rarely = true)
        reconnect()
        assertEquals("both wait together", 1, waiting().size)
        leave()
        assertEquals(6L, cache.load("mac")!!["snapshotSequence"].long())
    }

    @Test
    fun `the folder without a project is written although the list has nothing new`() = runBlocking(Dispatchers.Default) {
        begin()
        reconnect()
        list.scratch("/p")
        cache.save("mac", list)
        leave()
        assertEquals("/p", cache.load("mac")!!["scratchFolder"].str())
    }

    @Test
    fun `what the disk did not take is tried again without anything new`() = runBlocking(Dispatchers.Default) {
        begin()
        say("""{"kind":"cursor","sequence":6}""")
        // Nothing can be opened for writing.
        val next = File(folder, "mac.json.new").apply { mkdirs() }
        cache.save("mac", list)
        leave()
        assertEquals(Untouched, file.readText())
        next.delete()
        // It is written, but can't take its place, of which Android only tells the log.
        file.delete()
        File(file, "inside").mkdirs()
        reconnect()
        leave()
        assertTrue(file.isDirectory)
        file.deleteRecursively()
        reconnect()
        leave()
        assertEquals(6L, cache.load("mac")!!["snapshotSequence"].long())
    }

    @Test
    fun `a list that was deleted or can't be read is written again`() = runBlocking(Dispatchers.Default) {
        begin()
        cache.delete("mac")
        assertFalse(file.exists())
        cache.save("mac", list)
        leave()
        assertEquals(5L, cache.load("mac")!!["snapshotSequence"].long())
        file.writeText("{")
        assertFalse(cache.load("mac", ShellReducer()))
        cache.save("mac", list)
        leave()
        assertEquals(5L, cache.load("mac")!!["snapshotSequence"].long())
    }

    private companion object { const val Untouched = "untouched" }
}
