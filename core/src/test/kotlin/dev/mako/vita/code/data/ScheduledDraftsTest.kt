package dev.mako.vita.code.data

import android.app.Application
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ScheduledDraftsTest {
    @Test fun `restart keeps the latest encrypted prompt, moves it once and forgets a former pairing`() {
        PhoneKeys.install()
        val dir = Files.createTempDirectory("schedules").toFile()
        val first = ScheduledDraft(
            "a/paired", "one", "Test report", "A long private draft ".repeat(1200), false,
            "approval-required", "interval", "17:33", setOf(2, 4), null, "71",
        )
        val second = first.copy(pairing = "b/paired", commandId = "two", title = "Other")
        val moved = first.copy(pairing = second.pairing)
        var present = setOf(first.pairing, second.pairing)
        suspend fun restart(block: suspend ScheduledDrafts.() -> Unit) {
            val job = SupervisorJob()
            try {
                val store = ScheduledDrafts(Vault(dir), CoroutineScope(job + Dispatchers.Default)) { it in present }
                store.retain(present)
                store.block()
                store.flush()
            } finally { job.cancelAndJoin() }
        }
        try {
            runBlocking {
                withTimeout(10_000) {
                    restart {
                        keep(first.copy(prompt = "Initial edit"))
                        keep(second)
                        keep(first)
                        finishWriting()
                    }
                    assertFalse(dir.listFiles()!!.any { "A long private draft" in it.readText() })
                    restart {
                        assertEquals(listOf(first, second), all.filterNotNull().first())
                        val preview = all.value!!.first()
                        keep(moved)
                        assertFalse(discardIfUnchanged(preview))
                        remove(first.pairing, first.commandId)
                    }
                    restart {
                        assertEquals(listOf(moved, second), all.value)
                        remove(second.pairing, second.commandId)
                    }
                    restart { assertEquals(listOf(moved), all.value) }
                    present = setOf("b/replacement")
                    restart {
                        keep(moved)
                        assertEquals(emptyList<ScheduledDraft>(), all.value)
                    }
                    present = setOf(second.pairing)
                    restart { assertEquals(emptyList<ScheduledDraft>(), all.value) }
                }
            }
        } finally { dir.deleteRecursively() }
    }
}
