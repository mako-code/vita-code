package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.str
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The app's own connection, saved files and open threads against a computer that is restored from a backup. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RestoredComputerTest {
    private val folder = Files.createTempDirectory("restored").toFile()
    private val cache = ThreadCache(RuntimeEnvironment.getApplication())
    private val open = ArrayList<AutoCloseable>()
    private fun computer(names: Boolean = true) = LogComputer(names).also { open += it }
    private fun phone(computer: LogComputer) = LogPhone(computer, folder).also { open += it; it.connection.start() }

    @After
    fun close() {
        open.asReversed().forEach { it.close() }
        folder.deleteRecursively()
    }

    private class Reading(val session: ThreadSession, val job: Job) {
        fun words() = session.state.value.messages.map { it.text }
    }

    private fun LogPhone.read(thread: String): Reading = ThreadSession(connection, thread, cache).let { Reading(it, scope.launch { it.run() }) }
    private fun LogComputer.titles() = logs.threads().mapValues { it.value.joinToString("|") }
    private suspend fun LogPhone.same(computer: LogComputer, reading: Reading? = null, thread: String = "a") = until("the same as the computer") {
        connection.shell.value.live && titles() == computer.titles() && (reading == null || reading.session.phase.value == ThreadPhase.Live && reading.words() == computer.logs.texts(thread))
    }

    /** Every number that was sent went with the name of its log. */
    private fun LogComputer.paired() = assertTrue("$asked", asked.all { ("afterSequence" in it) == ("eventLogId" in it) })

    private fun run(block: suspend CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Default, block)

    /** Loses two turns and a thread, and says other things until the numbers are past where they were. */
    private fun LogComputer.restore(backup: EventLogs.Disk, names: Boolean = true) = again(names) {
        disk = backup
        start(names)
        write("a", "new one"); write("c", "another"); write("a", "new two"); write("c", "more"); write("a", "new three")
    }

    private fun LogComputer.begin(): EventLogs.Disk {
        write("a", "kept"); write("b", "quiet")
        val backup = logs.disk
        write("a", "lost one"); write("lost", "never was"); write("a", "lost two")
        return backup
    }

    @Test
    fun `turns that are gone leave an open thread and the list`() = run {
        val computer = computer()
        val backup = computer.begin()
        val phone = phone(computer)
        phone.online()
        val reading = phone.read("a")
        var beside = ThreadState()
        phone.scope.launch { phone.connection.thread("a").collect { beside = it } }
        phone.same(computer, reading)
        phone.until("the thread beside it") { beside.live && beside.messages.size == 3 }
        computer.restore(backup)
        phone.same(computer, reading)
        assertEquals(listOf("kept", "new one", "new two", "new three"), reading.words())
        phone.until("the thread beside it") { beside.live && beside.messages.map { it.text } == reading.words() }
        assertNull(phone.connection.shell.value.threads["lost"])
        // What happens from now on arrives as ever.
        computer.write("a", "after it")
        phone.same(computer, reading)
        computer.paired()
    }

    @Test
    fun `it is the name of the log that takes them away`() = run {
        val computer = computer()
        val backup = computer.begin()
        val phone = phone(computer)
        phone.online()
        val reading = phone.read("a")
        phone.same(computer, reading)
        computer.logs.deaf = true
        computer.restore(backup)
        phone.until("the last turn") { reading.session.phase.value == ThreadPhase.Live && "new three" in reading.words() }
        assertTrue("${reading.words()}", "lost one" in reading.words() && "new one" !in reading.words())
    }

    @Test
    fun `an app that was closed meanwhile shows nothing that is gone`() = run {
        for (overWeb in listOf(true, false)) {
            folder.deleteRecursively()
            cache.deleteAll(StandInMac.Id)
            val computer = computer().apply { web200 = overWeb }
            val backup = computer.begin()
            phone(computer).run {
                online()
                val reading = read("a")
                same(computer, reading)
                reading.job.cancelAndJoin()
                leave()
            }
            assertEquals(computer.logs.log, cache.load(StandInMac.Id, "a")!!.eventLogId)
            computer.stop()
            val phone = phone(computer)
            val reading = phone.read("a")
            phone.until("what was saved") { reading.words().size == 3 && phone.titles().size == 3 }
            assertEquals("offline it is what it was", listOf("kept", "lost one", "lost two"), reading.words())
            computer.asked.clear()
            computer.restore(backup)
            phone.same(computer, reading)
            assertTrue("it told where it was", computer.asked.first()["afterSequence"].long()!! > 0)
            computer.paired()
            reading.job.cancelAndJoin()
            assertEquals(computer.logs.texts("a"), cache.load(StandInMac.Id, "a")!!.messages.map { it.text })
        }
    }

    @Test
    fun `a thread that is gone says so and its copy goes`() = run {
        val computer = computer()
        val backup = computer.begin()
        val phone = phone(computer)
        phone.online()
        val reading = phone.read("lost")
        phone.same(computer, reading, "lost")
        cache.save(StandInMac.Id, "lost", reading.session.state.value)
        computer.restore(backup)
        phone.until("missing") { reading.session.phase.value == ThreadPhase.Missing }
        phone.same(computer)
        reading.job.cancelAndJoin()
        assertNull(cache.load(StandInMac.Id, "lost"))
    }

    @Test
    fun `a computer that only started again sends what was missed and no snapshot`() = run {
        val computer = computer()
        computer.begin()
        var phone = phone(computer)
        phone.online()
        var reading = phone.read("a")
        phone.same(computer, reading)
        val before = computer.lists.get() to computer.pages.get()
        computer.again(version = "2.1") { write("a", "while away") }
        phone.same(computer, reading)
        assertEquals(before, computer.lists.get() to computer.pages.get())
        reading.job.cancelAndJoin()
        phone.leave()
        computer.again { write("a", "while closed") }
        phone = phone(computer)
        reading = phone.read("a")
        phone.same(computer, reading)
        assertEquals(before, computer.lists.get() to computer.pages.get())
        computer.paired()
    }

    @Test
    fun `a computer that names no log is asked exactly as before`() = run {
        val computer = computer(names = false)
        computer.begin()
        var phone = phone(computer)
        phone.online()
        var reading = phone.read("a")
        phone.same(computer, reading)
        val before = computer.lists.get() to computer.pages.get()
        computer.again(names = false, version = "1.1") { write("a", "while away") }
        phone.same(computer, reading)
        reading.job.cancelAndJoin()
        phone.leave()
        computer.again(names = false) { write("a", "while closed") }
        phone = phone(computer)
        reading = phone.read("a")
        phone.same(computer, reading)
        assertEquals(before, computer.lists.get() to computer.pages.get())
        assertTrue(computer.asked.none { "eventLogId" in it })
        assertNull(cache.load(StandInMac.Id, "a")?.eventLogId)
    }

    @Test
    fun `a restored computer with an older server is read anew`() = run {
        val computer = computer()
        val backup = computer.begin()
        val phone = phone(computer)
        phone.online()
        val reading = phone.read("a")
        phone.same(computer, reading)
        computer.restore(backup, names = false)
        phone.same(computer, reading)
        assertNull(reading.session.state.value.eventLogId)
        computer.write("a", "after it")
        phone.same(computer, reading)
    }

    @Test
    fun `what a phone saved before the update is read, and read anew from a computer that names its log`() = run {
        val computer = computer()
        val backup = computer.begin()
        // As version 0.6.1 left them: a list and a thread, both without a name.
        val list = computer.logs.list(dev.mako.vita.code.testing.json("{}")).first()["snapshot"] as kotlinx.serialization.json.JsonObject
        File(folder, "shells").mkdirs()
        File(folder, "shells/${StandInMac.Id}.json").writeText(kotlinx.serialization.json.JsonObject(list - "eventLogId").toString())
        val thread = dev.mako.vita.protocol.threadStateOf(computer.logs.page("a")!!).copy(eventLogId = null)
        cache.save(StandInMac.Id, "a", thread)
        val file = File(RuntimeEnvironment.getApplication().filesDir, "threads").listFiles()!!.single { it.name.endsWith("-a") }
        java.util.zip.GZIPOutputStream(file.outputStream()).use { it.write(WireJson.encodeToString(ThreadState.serializer(), thread).toByteArray()) }
        computer.stop()
        val phone = phone(computer)
        val reading = phone.read("a")
        phone.until("what was saved") { reading.words().size == 3 && phone.titles().size == 3 }
        computer.restore(backup)
        phone.same(computer, reading)
        assertEquals(computer.logs.log, phone.connection.shell.value.eventLogId)
        // Once is enough.
        val before = computer.lists.get() to computer.pages.get()
        computer.again { write("a", "later") }
        phone.same(computer, reading)
        assertEquals(before, computer.lists.get() to computer.pages.get())
    }

    @Test
    fun `a thread moves to the better route without waiting for a break or rereading the page`() = run {
        val computer = computer()
        computer.begin()
        val phone = phone(computer)
        phone.online()
        val reading = phone.read("a")
        phone.same(computer, reading)
        val better = SavedRoute.paired(computer.url.replace("127.0.0.1", "localhost").toHttpUrl(), Credential.Bearer("token"))
        val pages = computer.pages.get()
        computer.write("a", "before the move")
        phone.connection.setRoutes(listOf(better) + phone.connection.saved.routes)
        computer.write("a", "during the move")
        phone.until("the better route") { phone.connection.route.value?.id == better.id }
        phone.until("the first socket is no longer needed") { computer.ways == 1 }
        computer.write("a", "after the move")
        phone.same(computer, reading)
        assertEquals("resumed without a snapshot", pages, computer.pages.get())
        computer.cutFirst()
        computer.write("a", "after the break")
        phone.same(computer, reading)
        computer.write("a", "and later")
        phone.same(computer, reading)
        computer.paired()
    }

    @Test
    fun `a page fetched in the background is kept with its log`() = run {
        val computer = computer()
        computer.begin()
        val phone = phone(computer)
        phone.online()
        phone.until("the session's permissions") { phone.connection.scopes.value != null }
        assertNotNull(cache.fetch(phone.connection, "a"))
        assertEquals(computer.logs.log, cache.load(StandInMac.Id, "a")!!.eventLogId)
        val seen = computer.pages.get()
        val reading = phone.read("a")
        phone.same(computer, reading)
        assertEquals("it goes on from the page", seen, computer.pages.get())
        assertEquals(computer.logs.log, computer.asked.last { it["threadId"].str() == "a" }["eventLogId"].str())
    }

    @Test
    fun `a background page with no chat permission never reaches the computer`() = run {
        val computer = computer().apply { permissions = emptyList() }
        computer.begin()
        val phone = phone(computer)
        phone.online()
        phone.until("the session's permissions") { phone.connection.scopes.value != null }
        val before = computer.pages.get()
        assertNull(cache.fetch(phone.connection, "a"))
        assertEquals(before, computer.pages.get())
        assertNull(cache.load(StandInMac.Id, "a"))
    }

    @Test
    fun `a saved list that makes no sense costs the list and not the start`() = run {
        val computer = computer()
        computer.begin()
        File(folder, "shells").mkdirs()
        for (words in listOf("", "{", "[]", """{"snapshotSequence":900,"eventLogId":"x","projects":[{"id":"p"}],"threads":[]}""", """{"snapshotSequence":900,"projects":[],"threads":[{"id":"a"}]}""")) {
            File(folder, "shells/${StandInMac.Id}.json").writeText(words)
            phone(computer).run {
                online()
                same(computer)
                close()
            }
        }
    }
}
