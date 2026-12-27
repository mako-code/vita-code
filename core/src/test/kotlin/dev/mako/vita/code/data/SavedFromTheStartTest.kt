package dev.mako.vita.code.data

import android.app.Application
import androidx.compose.runtime.snapshots.Snapshot
import java.io.File
import java.nio.file.Files
import java.security.Security
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What changes while the app is still starting, such as a text that is shared to it, is saved, too. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SavedFromTheStartTest {
    private val folder = Files.createTempDirectory("start").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun close() {
        scope.cancel()
        folder.deleteRecursively()
    }

    /** Nobody gets a turn on [dispatcher] while [work] runs, as on a phone that is busy with a start. */
    private fun <T> busy(dispatcher: CoroutineDispatcher, work: () -> T): T {
        val cores = Runtime.getRuntime().availableProcessors()
        val turns = if (dispatcher === Dispatchers.IO) maxOf(64, cores) else maxOf(2, cores)
        val taken = CountDownLatch(turns)
        val free = CountDownLatch(1)
        repeat(turns) { CoroutineScope(dispatcher).launch { taken.countDown(); free.await() } }
        taken.await()
        return try { work() } finally { free.countDown() }
    }

    private fun drafts() = Drafts(Vault(folder), AttachmentFiles(File(folder, "files")), scope)
    private fun shared(during: CoroutineDispatcher) = runBlocking {
        Security.addProvider(PhoneKeys)
        val drafts = busy(during) {
            drafts().also { it.open("task:new").insert("Shared"); Snapshot.sendApplyNotifications(); Thread.sleep(400) }
        }
        drafts.awaitLoaded()
        delay(1_500)
        drafts().also { it.awaitLoaded() }.open("task:new").string.trim()
    }

    @Test
    fun `a text that comes before the drafts were read is kept`() = assertEquals("Shared", shared(during = Dispatchers.IO))

    @Test
    fun `a text that comes before anybody watches its draft is kept`() = assertEquals("Shared", shared(during = Dispatchers.Default))

    @Test
    fun `a setting that is changed at once is kept`() = runBlocking {
        val file = File(folder, "prefs.json")
        val name = pref("name", "none")
        busy(Dispatchers.IO) { Prefs(file, scope)[name] = "Mine" }
        delay(1_500)
        assertEquals("Mine", Prefs(file, scope)[name])
    }
}
