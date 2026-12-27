package dev.mako.vita.code.data

import android.app.Application
import androidx.compose.runtime.snapshots.Snapshot
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A change made at startup can arrive before either the disk read or the observer runs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SavedFromTheStartTest {
    private val folder = Files.createTempDirectory("start").toFile()
    private val disk = StandardTestDispatcher()
    private val observer = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + observer)

    @After
    fun close() {
        scope.cancel()
        observer.scheduler.runCurrent()
        disk.scheduler.runCurrent()
        folder.deleteRecursively()
    }

    private fun drafts() = Drafts(Vault(folder), AttachmentFiles(File(folder, "files")), scope, io = disk, observe = observer)

    private fun shared(beforeRead: Boolean) {
        PhoneKeys.install()
        val original = drafts()
        if (!beforeRead) disk.scheduler.runCurrent()
        assertEquals(!beforeRead, original.whole)

        // The editor can receive a share synchronously. Do not start a queued
        // observer until after the edit, and keep the disk queue independent.
        original.open("task:new").insert("Shared")
        Snapshot.sendApplyNotifications()
        observer.scheduler.runCurrent()
        assertEquals(!beforeRead, original.whole)
        disk.scheduler.advanceTimeBy(300)
        assertTrue(original.whole)
        val format = MapSerializer(String.serializer(), SavedDraft.serializer())
        assertEquals("Shared", Vault(folder).read("drafts", format)?.get("task:new")?.text?.trim())
        val restored = drafts()
        disk.scheduler.runCurrent()
        assertEquals("Shared", restored.open("task:new").string.trim())
    }

    @Test
    fun `a text that comes before the drafts were read is kept`() = shared(beforeRead = true)

    @Test
    fun `a text that comes before anybody watches its draft is kept`() = shared(beforeRead = false)

    @Test
    fun `a setting that is changed at once is kept`() {
        val file = File(folder, "prefs.json")
        val name = pref("name", "none")
        Prefs(file, scope, io = disk)[name] = "Mine"
        assertFalse(file.exists())
        disk.scheduler.advanceTimeBy(300)
        assertEquals("Mine", Prefs(file, scope, io = disk)[name])
    }
}
