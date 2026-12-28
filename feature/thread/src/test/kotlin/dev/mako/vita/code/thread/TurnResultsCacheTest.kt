package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.thread.Script.Companion.Folder
import dev.mako.vita.protocol.CheckpointFile
import dev.mako.vita.protocol.ExecutionNode
import dev.mako.vita.protocol.FeedCache
import dev.mako.vita.protocol.FeedEntry
import dev.mako.vita.protocol.RunAttempt
import dev.mako.vita.protocol.RuntimeRequest
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.ToolCallVisibility
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.buildThreadFeed
import dev.mako.vita.protocol.feedRun
import dev.mako.vita.protocol.foldTurns
import dev.mako.vita.protocol.turnsOf
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a turn came to is worked out again only when something it was worked out from is another. The same instance says that it was not. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TurnResultsCacheTest {
    /** Reads one conversation again and again, as the page does, and compares it each time with a first reading. */
    private class Reader {
        var feeds = FeedCache()
        val cache = TurnResultsCache()

        fun read(state: ThreadState, visibility: ToolCallVisibility = ToolCallVisibility.showAll, folded: Set<String> = emptySet()): Map<String, TurnResults> {
            fun shown(feed: List<FeedEntry>) = foldTurns(feed, turnsOf(feed, state, state.feedRun()), folded)
            val results = turnResults(state, shown(buildThreadFeed(state, feeds)), visibility, cache)
            assertEquals(turnResults(state, shown(buildThreadFeed(state)), visibility), results)
            return results
        }
    }

    /** The same conversation with one entry changed in its place. Every other row stays the same instance, as when the wire changes one. */
    private fun ThreadState.changed(id: String, change: (TurnItem) -> TurnItem): ThreadState {
        assertTrue(rows.any { it.item.id == id })
        val next = rows.map { if (it.item.id == id) it.copy(item = change(it.item)) else it }
        return copy(rows = next, items = next.map { it.item })
    }

    private fun ThreadState.command(words: String) = items.first { it.input == JsonPrimitive(words) }.id

    /** A long finished turn that stays open, and a long one that goes on and answers. */
    private fun long() = Script().apply {
        turn("Check every module")
        repeat(200) { ran("./gradlew :one$it:test", status = if (it == 7) "failed" else "completed", exit = if (it == 7) 1 else 0) }
        say("One of them fails.")
        done(listOf(CheckpointFile("One.kt", additions = 2)))
        turn("And the others")
        repeat(200) { ran("./gradlew :two$it:test") }
        edited("$Folder/Two.kt", Script.Diff, 1, 1)
        looked("$Folder/list-before.png", 411, 891)
        looked("$Folder/list-after.png", 411, 891)
        say("They", streaming = true)
    }.state()

    @Test fun `an answer that grows below long open turns has no command read again`() {
        val reader = Reader()
        var state = long()
        val first = reader.read(state)
        assertEquals(1, first.getValue("r1").failures)
        assertEquals(200, first.getValue("r2").commands.size)
        assertNotNull(first.getValue("r2").captures)
        val answer = state.items.last().id
        repeat(20) {
            state = state.changed(answer) { it.copy(text = it.text + " all pass", updatedAt = it.updatedAt + 50) }
            val next = reader.read(state)
            assertEquals(first.keys, next.keys)
            for ((run, result) in first) assertSame(run, result, next.getValue(run))
        }
        val ended = reader.read(state.changed(answer) { it.copy(streaming = false, status = "completed") })
        assertSame(first.getValue("r2"), ended.getValue("r2"))
    }

    @Test fun `a step that changes in its place is read again, and only in its own turn`() {
        val reader = Reader()
        var state = long()
        var last = reader.read(state)
        fun change(id: String, change: (TurnItem) -> TurnItem): TurnResults {
            state = state.changed(id, change)
            val next = reader.read(state)
            assertSame(last.getValue("r1"), next.getValue("r1"))
            assertNotSame(last.getValue("r2"), next.getValue("r2"))
            last = next
            return next.getValue("r2")
        }
        val id = state.command("./gradlew :two100:test")
        assertEquals(1, change(id) { it.copy(status = "failed", exitCode = 1) }.failures)
        assertEquals("another command says nothing of tests", 199, change(id) { it.copy(status = "completed", exitCode = 0, input = JsonPrimitive("echo done")) }.commands.size)
        assertTrue(change(state.items.first { it.type == "file_change" }.id) { it.copy(diffStr = null) }.edits.isEmpty())
        assertNull(change(state.items.last { it.viewedImagePath != null }.id) { it.copy(viewedImagePath = "$Folder/other.png") }.captures)
    }

    @Test fun `steps that come, go or change places are read again`() {
        val reader = Reader()
        val script = Script().apply {
            turn("Check it")
            ran("./gradlew test", status = "failed", exit = 1)
        }
        val failed = script.state()
        assertEquals(1, reader.read(failed).getValue("r1").failures)
        script.ran("./gradlew test")
        val passed = script.state().let { all -> all.copy(rows = failed.rows + all.rows.last()) }
        val recovered = reader.read(passed).getValue("r1")
        assertTrue(recovered.recovered)
        assertEquals(0, recovered.failures)
        // The failure is the newer one now.
        val turned = passed.copy(rows = listOf(passed.rows[0], passed.rows[2], passed.rows[1]))
        assertEquals(1, reader.read(turned).getValue("r1").failures)
        assertEquals(1, reader.read(failed).getValue("r1").failures)
        assertTrue(reader.read(failed.copy(rows = failed.rows.take(1))).isEmpty())
        assertTrue("nothing is kept of what is gone", reader.cache.steps.isEmpty() && reader.cache.results.isEmpty())
    }

    @Test fun `a checkpoint that comes, changes or goes is seen without a change in the steps`() {
        val reader = Reader()
        val state = long()
        val first = reader.read(state)
        val point = state.checkpoints.single()
        val more = point.copy(files = point.files + CheckpointFile("Three.kt", additions = 5))
        val changed = reader.read(state.copy(checkpoints = listOf(more)))
        assertSame(more, changed.getValue("r1").checkpoint)
        assertSame(first.getValue("r2"), changed.getValue("r2"))
        val second = point.copy(id = "c2", runId = "r2")
        val both = reader.read(state.copy(checkpoints = listOf(more, second)))
        assertSame(changed.getValue("r1"), both.getValue("r1"))
        assertSame(second, both.getValue("r2").checkpoint)
        assertNull(reader.read(state.copy(checkpoints = emptyList())).getValue("r1").checkpoint)
    }

    @Test fun `what is shown of the calls and which turns are folded count`() {
        val reader = Reader()
        val state = long()
        assertEquals(200, reader.read(state).getValue("r2").commands.size)
        val quiet = reader.read(state, ToolCallVisibility.hideSuccessful)
        assertTrue(quiet.getValue("r2").run { commands.isEmpty() && edits.isEmpty() && captures == null })
        assertEquals(1, quiet.getValue("r1").failures)
        for (hidden in listOf(ToolCallVisibility.hideAll, ToolCallVisibility.zen)) assertEquals(setOf("r1"), reader.read(state, hidden).keys)
        val open = reader.read(state)
        assertEquals(200, open.getValue("r1").commands.size)
        val folded = reader.read(state, folded = setOf("r1"))
        assertTrue("its checkpoint is all that is left", folded.getValue("r1").run { commands.isEmpty() && checkpoint != null })
        assertSame(open.getValue("r2"), folded.getValue("r2"))
        assertTrue("the steps of a folded turn are let go", "r1" !in reader.cache.steps)
        assertEquals(200, reader.read(state).getValue("r1").commands.size)
    }

    @Test fun `another attempt, another thread and another language count, and a request does not`() {
        val reader = Reader()
        val plain = Script().apply {
            turn("Check it")
            ran("./gradlew test", status = "failed", exit = 1)
            ran("./gradlew test")
            looked("$Folder/list-before.png", 411, 891)
            looked("$Folder/list-after.png", 411, 891)
        }.state()
        val again = plain.command("./gradlew test")
        val state = plain.changed(again) { it.copy(nodeId = "n") }.let { all -> all.changed(all.items.last { it.type == "command_execution" }.id) { it.copy(nodeId = "n") } }
        val first = reader.read(state).getValue("r1")
        assertTrue(first.recovered)
        assertNotNull(first.captures)

        val asked = state.copy(requests = listOf(RuntimeRequest("q", "command", "pending", createdAt = 1)))
        assertSame(first, reader.read(asked).getValue("r1"))

        // The rows are the same. Which attempt they belong to comes from the tree of steps.
        val tree = state.copy(attempts = listOf(RunAttempt("a1", "r1", "root", "running")), nodes = listOf(ExecutionNode("n", "r1", rootNodeId = "root")))
        val moved = reader.read(tree).getValue("r1")
        assertNotSame(first, moved)
        assertTrue(moved.commands.all { it.attemptId == "a1" })

        val elsewhere = tree.copy(thread = JsonObject(mapOf("id" to JsonPrimitive("other"))))
        assertNull(reader.read(elsewhere).getValue("r1").captures)

        // Another language has the words of every step made anew.
        val before = reader.read(tree).getValue("r1")
        reader.feeds = FeedCache()
        val after = reader.read(tree).getValue("r1")
        assertNotSame(before, after)
        assertTrue(after.commands.indices.all { after.commands[it] !== before.commands[it] })
    }
}
