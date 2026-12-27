package dev.mako.vita.code.thread

import dev.mako.vita.code.data.ThreadCache
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Lineage
import dev.mako.vita.protocol.ThreadState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import dev.mako.vita.protocol.CheckpointFile
import dev.mako.vita.protocol.ToolCallVisibility
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ForkComparisonTest {
    private val stage = ThreadStage()
    @After fun close() = stage.end()

    private val question = "How can we keep the list smooth while messages arrive?"
    private val parent = Script().apply {
        turn(question)
        ran("./gradlew test")
        say("I gave each conversation a stable key. The list now reuses rows when their positions change.")
        done(listOf(CheckpointFile("home/ThreadList.kt", additions = 8, deletions = 3)))
    }.state()
    private val fork = Fork("t", "fork", "r1")
    private fun child(prompt: String = question): ThreadState {
        val content = Script().apply {
            turn(prompt)
            ran("./gradlew check", "Check the build", status = "failed", exit = 1)
            say("I moved sorting off the UI thread and update only the visible rows. One check still fails.")
            done(listOf(CheckpointFile("home/Threads.kt", additions = 21, deletions = 9)))
        }.state()
        return content.copy(
            thread = buildJsonObject { put("id", "fork") },
            rows = content.rows.map { it.copy(sourceThreadId = "fork", item = it.item.copy(threadId = "fork")) },
            items = content.items.map { it.copy(threadId = "fork") },
        )
    }

    @Test fun `a copied answer cannot be an alternative and a different question is labelled separately`() {
        fun options(state: ThreadState) = alternatives(fork, parent, state, ToolCallVisibility.showAll)
        assertTrue(options(parent.copy(rows = parent.rows.map { it.copy(visibility = "inherited") })).isEmpty())
        assertFalse(options(child("Try it again")).single().shared)
        val pair = options(child()).single()
        assertTrue(pair.shared)
        assertEquals(1, pair.fork.result!!.failures)
        assertEquals(0, pair.original.result!!.failures)
    }

    @Test fun `the branch selector reads cached results and routes a file to its exact thread and run`() = with(stage) {
        val shell = Script.shell()
        val peer = shell.threads.getValue("t").copy(
            id = "fork", title = "Move sorting off the UI thread", branch = "async-sort",
            lineage = Lineage("t", "fork"), forkedFrom = buildJsonObject { put("runId", "r1") },
        )
        val related = shell.copy(threads = shell.threads + ("fork" to peer))
        assertEquals(listOf(fork), related.forksOf(peer))
        assertTrue(related.forksOf(peer.copy(lineage = peer.lineage.copy(sideChat = true))).isEmpty())
        show(related, parent)
        runBlocking { ThreadCache.of(graph.context).save(host.environmentId, "fork", child()) }
        tap("Smooth chats list")
        tap("Compare answers")
        assertTrue(words().toString(), sees("home/ThreadList.kt"))
        shot("chat-original")
        tap("Fork")
        assertTrue(words().toString(), sees("home/Threads.kt") && sees("Only here"))
        shot("chat-fork")
        tap("home/Threads.kt")
        assertEquals(Route.Review(host.environmentId, "fork", "home/Threads.kt", "r1"), opened.last())
    }
}
