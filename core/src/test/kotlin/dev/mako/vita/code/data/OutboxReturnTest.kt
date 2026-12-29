package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.protocol.TaskPlace
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class OutboxReturnTest {
    private enum class Stop { AfterMark, AfterDraft, AfterRemoval, OutboxFull }

    /** Interrupt the outbox writes on either side of the actual encrypted draft write. */
    private class Interrupted : CancellationException()
    private class Disk : OutboxStore {
        @Volatile var saved = emptyList<Outgoing>()
        var stop: Stop? = null
        override suspend fun read() = saved
        override fun write(entries: List<Outgoing>) { saved = entries }
        override fun save(entries: () -> List<Outgoing>): Boolean {
            val next = entries()
            if (stop == Stop.OutboxFull) return false
            if (next.isEmpty() && stop == Stop.AfterDraft) throw Interrupted()
            saved = next
            if (next.isEmpty() && stop == Stop.AfterRemoval || next.any { it.returning != null } && stop == Stop.AfterMark) throw Interrupted()
            return true
        }
    }

    private class Phone(val folder: File, val disk: Disk) {
        val machine = MutableStateFlow<EnvironmentConnection?>(null)

        suspend fun start(background: Boolean = false, use: suspend (Outbox, Drafts) -> Unit) {
            val job = SupervisorJob()
            try {
                val scope = CoroutineScope(job + Dispatchers.Default)
                val drafts = Drafts(Vault(folder), AttachmentFiles(File(folder, "files")), scope)
                val box = Outbox(disk, { null }, scope, drafts, null, current = { machine }, backgroundStart = background)
                box.awaitLoaded()
                box.retryReturns()
                use(box, drafts)
            } finally {
                job.cancelAndJoin()
            }
        }
    }

    private fun phone(block: suspend Phone.() -> Unit) {
        PhoneKeys.install()
        val folder = Files.createTempDirectory("returns").toFile()
        try {
            runBlocking { Phone(folder, Disk()).block() }
        } finally {
            folder.setWritable(true)
            folder.deleteRecursively()
        }
    }

    private val own = Drafts.thread("a", "t")
    private val place = TaskPlace("a", "p")

    @Test fun `every interruption preserves attachments, follow-ups and edits exactly once`() {
        for (stop in Stop.entries) phone {
            val task = Drafts.task("one")
            start { box, drafts ->
                val file = drafts.files.create("txt").apply { writeText("document") }
                val attached = DraftFile("file", "notes.txt", "text/plain", 8, file.name)
                val first = box.send("a", "t", OutgoingMessage("one", "First", listOf(attached), place = place))
                box.send("a", "t", OutgoingMessage(text = "Then"))
                box.send("a", "t", OutgoingMessage(text = "Last"))
                drafts.open(own).setText("Typing")
                drafts.open(task).setText("Earlier edit")
                assertTrue(drafts.saveBeforeUpdate())
                disk.stop = stop
                val failure = runCatching { box.recall(first.id) }.exceptionOrNull()
                if (stop == Stop.OutboxFull) assertEquals(null, failure) else assertTrue("$stop $failure", failure is Interrupted)
                if (stop == Stop.AfterMark || stop == Stop.AfterDraft) {
                    assertEquals(3, disk.saved.size)
                    assertTrue(disk.saved.all { it.blocked && it.returning?.id == first.id })
                    if (stop == Stop.AfterMark) {
                        // ThreadScreen uses the first message until it can open the returned draft.
                        assertEquals(first.id, box.unseen("a", "t").first().firstOrNull()?.id)
                    }
                }
                disk.stop = null
            }
            repeat(2) {
                start { box, drafts ->
                    assertTrue("$stop", box.entries.value.isEmpty() && disk.saved.isEmpty())
                    val restored = drafts.open(task)
                    assertEquals("$stop", "First\n\nThen\n\nLast\n\nEarlier edit\n\nTyping", restored.string)
                    assertEquals(place, restored.place)
                    assertEquals("document", drafts.files.of(restored.files.single()).readText())
                    assertTrue(drafts.open(own).blank)
                }
            }
        }
    }

    @Test fun `when the draft cannot be saved the queue remains blocked until a successful retry`() = phone {
        start { box, drafts ->
            val entry = box.send("a", "t", OutgoingMessage(text = "Waiting"))
            folder.setWritable(false)
            try {
                assertEquals("Waiting", box.recall(entry.id)?.string)
                assertTrue(disk.saved.single().blocked)
                assertTrue(box.entries.value.single().blocked)
                assertTrue(box.unseen("a", "t").first().isEmpty())
                assertFalse(drafts.storage.value.unsaved.isEmpty())
                drafts.open(own).setText("Edited instead")
                box.hold(entry.id, false)
                box.discard(entry.id)
                assertTrue(disk.saved.single().blocked)
            } finally {
                folder.setWritable(true)
            }
            box.retryReturns()
            assertTrue(box.idle)
        }
        start { box, drafts ->
            assertTrue(box.idle)
            assertEquals("Edited instead", drafts.open(own).string)
        }
    }

    @Test fun `recalling the only message releases an offline wait and a new send gets one listener`() = phone {
        start { box, _ ->
            withTimeout(5_000) {
                repeat(3) {
                    val entry = box.send("a", "t", OutgoingMessage(text = "Waiting $it"))
                    machine.subscriptionCount.first { count -> count == 1 }
                    assertTrue(box.recall(entry.id) != null)
                    machine.subscriptionCount.first { count -> count == 0 }
                }
            }
        }
    }

    @Test fun `a worker-only restart keeps launches, uploads and commands for the app`() = phone {
        start { box, _ ->
            box.send("a", "t", OutgoingMessage(text = "Continue"))
            box.send("a", "launch", OutgoingMessage(text = "New", place = place))
            box.send("a", "compact", OutgoingMessage(text = "/compact"))
            box.command("a", "other", "thread.pin", JsonObject(emptyMap()))
            box.send("a", "upload", OutgoingMessage(text = "Image", files = listOf(
                DraftFile(name = "shot", mimeType = "image/png", sizeBytes = 5, file = "photo.png"),
            )))
        }
        start(background = true) { box, _ ->
            assertEquals(listOf("t"), box.entries.value.filterNot { it.blocked }.map { it.threadId })
            box.screenShown()
            assertTrue(box.entries.value.none { it.blocked })
        }
    }

    @Test fun `a refused message for a deleted project recovers without the deleted destination`() = phone {
        val note = DraftNote(DraftNote.Kind.ThreadDeleted)
        val message = OutgoingMessage(text = "Bring this back")
        disk.saved = listOf(Outgoing("first", "a", "t", "send", JsonObject(emptyMap()), message = message,
            returning = DraftReturn("first", note, true, null)))
        start { box, drafts ->
            val task = drafts.open(Drafts.task(message.messageId))
            assertTrue(box.idle)
            assertEquals("Bring this back", task.string)
            assertEquals(null, task.place)
            assertEquals(listOf(note), task.notes)
        }
    }
}
