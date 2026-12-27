package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ShellReducer
import dev.mako.vita.protocol.long
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What Home begins with after Android, or the user, ended the app at any moment, while the computer can't be reached. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class KeptListTest {
    private val folder = Files.createTempDirectory("kept").toFile()
    private val open = ArrayList<AutoCloseable>()
    private val computer = LogComputer().also { open += it }
    private fun phone() = LogPhone(computer, folder).also { open += it; it.connection.start() }
    private fun LogComputer.titles() = logs.threads().mapValues { it.value.joinToString("|") }

    @After
    fun close() {
        open.asReversed().forEach { it.close() }
        folder.deleteRecursively()
    }

    /** An app that has its list saved and shows it. */
    private suspend fun running(): LogPhone {
        phone().run { until("the list") { connection.shell.value.live && titles() == computer.titles() }; leave() }
        return phone().apply { until("the list") { connection.shell.value.live && titles() == computer.titles() } }
    }

    /** The app is ended at most [ms] after it showed the last change, or as soon as that is on the disk, and starts without its computer. */
    private suspend fun LogPhone.killed(ms: Long = 1_500): Map<String, String> {
        until("the change") { titles() == computer.titles() }
        settle(ms)
        close()
        computer.stop()
        return phone().run { until("the saved list") { titles().isNotEmpty() }; titles() }
    }

    @Test
    fun `a thread that was deleted does not come back`() = runBlocking(Dispatchers.Default) {
        listOf("a", "b", "c").forEach { computer.write(it, "first") }
        val phone = running()
        computer.write("b", null)
        assertEquals(mapOf("a" to "first", "c" to "first"), phone.killed())
    }

    @Test
    fun `a new name is kept`() = runBlocking(Dispatchers.Default) {
        computer.write("a", "first")
        val phone = running()
        computer.write("a", "second")
        assertEquals(mapOf("a" to "first|second"), phone.killed())
    }

    @Test
    fun `a start that finds nothing new leaves the saved list alone`() = runBlocking(Dispatchers.Default) {
        computer.write("a", "first")
        val phone = running()
        val file = File(folder, "shells/${StandInMac.Id}.json").apply { writeText("untouched") }
        // Leaving the app writes at once whatever waits.
        phone.connection.alertness = Alertness.Listening
        delay(500)
        assertEquals("untouched", file.readText())
        // The mark is no list, but the next change is written over it.
        computer.write("a", "second")
        phone.until("the change") { phone.titles() == computer.titles() }
        phone.connection.alertness = Alertness.Asleep
        phone.settle(5_000)
        assertTrue(phone.saved())
    }

    @Test
    fun `what is decided while the list is being written is written, too`() = runBlocking(Dispatchers.Default) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val cache = ShellCache(File(folder, "lists"), scope)
        val rows = (0 until 2_000).joinToString(",") { StandInMac.row("t$it", "{}") }
        val list = ShellReducer().apply { replace(json("""{"snapshotSequence":1,"projects":[],"threads":[$rows]}""")) }
        var sequence = 1L
        fun change() {
            sequence++
            list.apply(json("""{"kind":"thread.removed","sequence":$sequence,"threadId":"t$sequence"}"""))
            cache.save("mac", list, decided = true)
        }
        // The second change comes a little later each time, so that some of them meet the first one's writing.
        repeat(60) { round ->
            change()
            val from = System.nanoTime()
            while (System.nanoTime() - from < round * 150_000L) Thread.onSpinWait()
            change()
            val end = System.nanoTime() + 3_000_000_000
            while (cache.load("mac")?.get("snapshotSequence").long() != sequence) {
                assertTrue("the change after ${round * 150} µs was not written", System.nanoTime() < end)
                delay(2)
            }
        }
        scope.cancel()
    }
}
