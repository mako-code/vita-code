package dev.mako.vita.code.data

import android.app.Application
import androidx.compose.runtime.snapshots.Snapshot
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
    fun `words are kept during continuous typing and the same draft is not written twice`() {
        PhoneKeys.install()
        val writing = drafts()
        disk.scheduler.runCurrent()
        val key = Drafts.thread("mac", "t")
        val draft = writing.open(key)
        val format = MapSerializer(String.serializer(), SavedDraft.serializer())
        fun kept() = Vault(folder).read("drafts", format)?.get(key)?.text.orEmpty()
        fun type(word: String) {
            draft.insert(word)
            Snapshot.sendApplyNotifications()
            observer.scheduler.runCurrent()
            disk.scheduler.runCurrent()
        }

        repeat(15) { type("word"); disk.scheduler.advanceTimeBy(100) }
        // Reopen from the file before typing stops, without asking the writer to flush.
        val restored = drafts()
        disk.scheduler.runCurrent()
        val during = restored.open(key).string
        assertTrue("kept: “$during”", during.split(' ').count { it == "word" } >= 10)
        disk.scheduler.advanceTimeBy(500)
        assertEquals(draft.string, kept())

        // The second edit arrives inside the first write window. Both should
        // be on disk at its end, without rewriting the file one window later.
        type("last")
        disk.scheduler.advanceTimeBy(50)
        type("edit")
        disk.scheduler.advanceTimeBy(160)
        assertEquals(draft.string, kept())
        val file = File(folder, "drafts")
        val saved = file.readBytes()
        disk.scheduler.advanceTimeBy(300)
        assertArrayEquals("The pending edit was already included in the first save", saved, file.readBytes())

        type("again")
        disk.scheduler.advanceTimeBy(250)
        assertEquals(draft.string, kept())
    }

    @Test
    fun `clearing a task after the installer saves it still counts before the next frame`() {
        PhoneKeys.install()
        val writing = drafts()
        disk.scheduler.runCurrent()
        val key = Drafts.task("review")
        val draft = writing.open(key)
        draft.setText("Review the changes")
        runBlocking { assertTrue(writing.saveBeforeUpdate()) }
        val format = MapSerializer(String.serializer(), SavedDraft.serializer())
        fun onDisk() = Vault(folder).read("drafts", format)?.get(key)?.text
        assertEquals("Review the changes", onDisk())

        // The installer was cancelled. The editor is blank again by the time the
        // observer first runs, though the on-disk draft is no longer blank.
        draft.setText("")
        Snapshot.sendApplyNotifications()
        observer.scheduler.runCurrent()
        disk.scheduler.advanceTimeBy(500)
        assertEquals(null, onDisk())
    }

    @Test
    fun `a draft discarded just after an update save stays gone on restart`() {
        PhoneKeys.install()
        val writing = drafts()
        disk.scheduler.runCurrent()
        val key = Drafts.thread("mac", "t")
        val format = MapSerializer(String.serializer(), SavedDraft.serializer())

        // The installer can be cancelled. Save and discard before the disk worker
        // has seen the intermediate map, which starts and ends empty.
        writing.open(key).setText("Ready to send")
        runBlocking { assertTrue(writing.saveBeforeUpdate()) }
        assertEquals("Ready to send", Vault(folder).read("drafts", format)?.get(key)?.text)
        writing.discard(key)
        disk.scheduler.advanceTimeBy(500)
        val restored = drafts()
        disk.scheduler.runCurrent()
        assertTrue("a discarded draft came back", restored.open(key).blank)
    }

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
