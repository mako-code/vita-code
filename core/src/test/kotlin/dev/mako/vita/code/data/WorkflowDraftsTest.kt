package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.protocol.WorkflowEdit
import dev.mako.vita.protocol.WorkflowFile
import dev.mako.vita.protocol.WorkflowFiles
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class WorkflowDraftsTest {
    @Test fun `restart restores encrypted code and its original only to the same pairing`() {
        PhoneKeys.install()
        val dir = Files.createTempDirectory("workflows").toFile()
        val original = WorkflowFile("demo.ts", "private original")
        val edit = WorkflowEdit("/defs", original, original.name, "private changes")
        val first = WorkflowDraft("a/key", "one", edit)
        val second = first.copy(pairing = "b/key", edit = edit.copy(source = "another edit"))
        val new = first.copy(draftId = "three", edit = edit.copy(original = null, name = "new.ts"))
        var paired = setOf(first.pairing, second.pairing)
        suspend fun restart(block: WorkflowDrafts.() -> Unit) {
            val job = SupervisorJob()
            try {
                val store = WorkflowDrafts(Vault(dir), CoroutineScope(job + Dispatchers.Default)) { it in paired }
                store.retain(paired)
                store.block()
                store.flush()
            } finally { job.cancelAndJoin() }
        }
        try {
            runBlocking {
                withTimeout(10_000) {
                    restart {
                        keep(first.copy(edit = edit.copy(source = "earlier")))
                        keep(second)
                        keep(first)
                        keep(new)
                        finishWriting()
                    }
                    assertFalse(dir.listFiles()!!.any { "private" in it.readText() || "demo.ts" in it.readText() })
                    restart {
                        assertEquals(listOf(new, first, second), all.value)
                        val restored = all.value!![1].edit
                        val changed = WorkflowFiles("/defs", false, listOf(original.copy(source = "a change on disk")))
                        assertEquals(WorkflowEdit.Problem.Changed, restored.problem(changed))
                        assertEquals(WorkflowEdit.Problem.Folder, restored.problem(changed.copy(directory = "/other")))
                        remove("a/replacement", first.draftId)
                        assertTrue(first in all.value!!)
                        remove(new.pairing, new.draftId)
                    }
                    restart { assertEquals(listOf(first, second), all.value) }
                    paired = setOf("a/replacement", second.pairing)
                    restart {
                        keep(first)
                        assertEquals(listOf(second), all.value)
                        remove(second.pairing, second.draftId)
                    }
                    restart { assertTrue(all.value!!.isEmpty()) }
                }
            }
        } finally { dir.deleteRecursively() }
    }
}
