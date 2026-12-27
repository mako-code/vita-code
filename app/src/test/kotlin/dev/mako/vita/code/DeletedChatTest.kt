package dev.mako.vita.code

import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Spare
import dev.mako.vita.code.data.ThreadCache
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.code.data.ThreadRead
import dev.mako.vita.code.data.ThreadSession
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.str
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class DeletedChatScene {
    protected fun connected(check: Phone.(StandInMac, EnvironmentConnection, ThreadCache) -> Unit) = StandInMac().use { mac ->
        Talk(mac, "t", "The orchard").apply { turn("How many trees?", "Twelve"); tell() }
        with(Phone()) {
            try {
                check(mac, join(mac), ThreadCache.of(app))
            } finally {
                end()
            }
        }
    }
}

class DeletedChatTest : DeletedChatScene() {
    private fun StandInMac.deleted(thread: String, sequence: Long) = push("orchestration.subscribeShell", buildJsonObject {
        put("kind", "thread.removed")
        put("sequence", sequence)
        put("threadId", thread)
        put("deleted", true)
    })

    @Test fun `a confirmed deletion erases an offline chat even after the list stopped showing it`() = connected { mac, host, cache ->
        runBlocking {
            cache.save(host.id, "t", ThreadState(sequence = 1))
            cache.save("other", "t", ThreadState(sequence = 2))
        }
        mac.remove("t")
        until("the row leaves") { "t" !in host.shell.value.threads }
        val removed = host.shell.value.sequence
        mac.deleted("t", removed)
        mac.deleted("elsewhere", removed + 1)
        until("replayed removals passed") { host.shell.value.sequence > removed }
        assertEquals("an archive or replay keeps its copy", 1L, runBlocking { cache.load(host.id, "t")?.sequence })
        mac.deleted("t", removed + 2)
        until("the deletion arrived") { host.shell.value.sequence >= removed + 2 }
        assertNull("the deleted chat", runBlocking { cache.load(host.id, "t") })
        assertEquals(2L, runBlocking { cache.load("other", "t")?.sequence })
    }

    @Test fun `closing the open chat cannot write it back after deletion`() = connected { mac, host, cache ->
        val session = ThreadSession(host, "t", cache)
        val reading = app.scope.launch { session.run() }
        until("a live chat") { session.phase.value == ThreadPhase.Live }
        assertTrue(session.state.value.rows.isNotEmpty())
        val next = host.shell.value.sequence + 1
        mac.deleted("t", next)
        until("the deletion arrived") { host.shell.value.sequence >= next }
        runBlocking {
            reading.cancelAndJoin()
            assertNull("a late save after deletion", cache.load(host.id, "t"))
        }
    }

    @Test fun `closing a chat after unpairing cannot put it back on the phone`() = connected { _, host, cache ->
        val session = ThreadSession(host, "t", cache)
        val reading = app.scope.launch { session.run() }
        until("a live chat") { session.phase.value == ThreadPhase.Live }
        runBlocking {
            cache.save(host.id, "t", session.state.value)
            graph.environments.remove(host.id)
        }
        until("the saved copy leaves") { cache.savedAt(host.id, "t") == 0L }
        runBlocking {
            reading.cancelAndJoin()
            assertNull("a late save after unpairing", cache.load(host.id, "t"))
        }
    }

    @Test fun `a restored chat with the same id can start a new offline copy`() = connected { mac, host, cache ->
        val rows = Spare.Chats<String>(4)
        val old = ThreadSession(host, "t", cache)
        val download = ThreadRead(host, "t")
        val other = ThreadSession(host, "another", cache)
        rows[old] = "Old"
        rows[other] = "Unchanged"
        assertEquals("Old", rows[ThreadSession(host, "t", cache)])
        mac.remove("t", deleted = true)
        until("removed") { !host.mayKeep("t") && "t" !in host.shell.value.threads }
        assertNull(rows[old])
        rows[old] = "Late"
        assertNull(rows[old])
        assertEquals("Unchanged", rows[other])
        Talk(mac, "t", "The restored garden").apply { turn("How many trees?", "Six"); tell() }
        until("restored") { host.mayKeep("t") && host.shell.value.threads["t"]?.title == "The restored garden" }
        val session = ThreadSession(host, "t", cache)
        val pending = java.io.File(app.cacheDir, "previous").apply { writeText("old") }
        val thumbnail = java.io.File(app.cacheDir, "restored").apply { writeText("new") }
        assertFalse(runBlocking { graph.environments.pictures.finishCopy(download, pending, thumbnail) })
        assertEquals("new", thumbnail.readText())
        assertNull(rows[session])
        rows[session] = "Restored"
        rows[old] = "Stale"
        assertEquals("Restored", rows[session])
        assertNull(rows[old])
        val reading = app.scope.launch { session.run() }
        until("the restored chat arrived") { session.phase.value == ThreadPhase.Live }
        runBlocking {
            reading.cancelAndJoin()
            assertEquals("The restored garden", cache.load(host.id, "t")?.thread?.get("title")?.str())
        }
    }
}

class DeletedOpenChatTest : DeletedChatScene() {
    @Test fun `a deletion on another computer closes the open chat even when its own stream says nothing`() = connected { mac, host, _ ->
        until("Home") { sees("The orchard") }
        follow("vitacode://threads/${host.id}/t")
        until("the conversation") { sees("Twelve") }
        mac.remove("t", deleted = true)
        until("the deleted chat closes", 4_000) { workspace.front == null && !sees("Twelve") }
    }
}

class DeletedChatGalleryTest : DeletedChatScene() {
    @Test fun `deleting the chat under its gallery returns to Home`() = connected { mac, host, _ ->
        until("Home") { sees("The orchard") }
        follow("vitacode://threads/${host.id}/t")
        until("the conversation") { sees("Twelve") }
        tap("Chat gallery")
        tap("Gallery")
        until("this chat's gallery") { sees("No pictures yet") }
        mac.remove("t", deleted = true)
        until("both pages leave", 4_000) { workspace.front == null && !sees("No pictures yet") && !sees("Twelve") }
    }
}
