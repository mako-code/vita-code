package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.protocol.Run
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TurnItem
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SmartRecapsTest {
    private val folder = Files.createTempDirectory("recaps").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val thread = ThreadKey("mac", "t")

    private fun state(turns: Int, last: String = "completed") = ThreadState(
        runs = List(turns) { Run("r$it", it.toLong(), if (it == turns - 1) last else "completed", requestedAt = 0, completedAt = (it + 1) * 100_000L) },
        items = List(turns) { listOf(item("u$it", "user_message", it, 0), item("a$it", "assistant_message", it, 1)) }.flatten(),
    )

    private fun item(id: String, type: String, run: Int, at: Int) = TurnItem(id = id, type = type, threadId = "t", runId = "r$run", ordinal = run * 2L + at, status = "completed", updatedAt = 0, text = "$type $run")

    private suspend fun until(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!check()) if (System.currentTimeMillis() > end) error("Never: $what") else delay(5)
    }

    // A recap appears in memory before its atomic file is committed. A new
    // instance reads that file only once, so finish the writes before reopening.
    private suspend fun awaitWrites() = withTimeout(5_000) {
        scope.coroutineContext.job.children.toList().joinAll()
    }

    @Test
    fun `each turn is written once, two at a time, and is there after a restart`(): Unit = runBlocking {
        val running = AtomicInteger()
        val most = AtomicInteger()
        val written = AtomicInteger()
        fun recaps() = SmartRecaps(folder, scope, { state(6) }) { _, turn, _ ->
            running.incrementAndGet().let { now -> most.updateAndGet { maxOf(it, now) } }
            delay(30)
            running.decrementAndGet()
            "Recap of ${turn.runId}, ${written.incrementAndGet()}"
        }
        val first = recaps()
        repeat(3) { for (run in 0 until 6) first.want(thread, state(6), "r$run") }
        until("all") { (0 until 6).all { first.of(thread, "r$it") != null } }
        assertEquals(6, written.get())
        assertEquals(2, most.get())
        // The newest stands for the thread until another turn has ended.
        assertTrue(first.newest(thread, 600_000)!!.startsWith("Recap of r5"))
        assertNull(first.newest(thread, 900_000))

        awaitWrites()
        val again = recaps()
        until("read back") { again.of(thread, "r3") != null }
        again.want(thread, state(6), "r3")
        again.wantNewest(thread, 600_000)
        delay(200)
        assertEquals(6, written.get())
    }

    @Test
    fun `a turn that goes on is left alone, and one that failed is not asked for again`(): Unit = runBlocking {
        val asked = AtomicInteger()
        val recaps = SmartRecaps(folder, scope, { state(2, "running") }) { _, _, _ -> asked.incrementAndGet(); throw SmartException("no") }
        recaps.want(thread, state(2, "running"), "r1")
        recaps.wantNewest(thread, 100_000)
        delay(100)
        assertEquals(0, asked.get())
        recaps.want(thread, state(2), "r0")
        until("tried") { asked.get() == 1 }
        delay(50)
        recaps.want(thread, state(2), "r0")
        delay(100)
        assertEquals(1, asked.get())
    }

    @Test
    fun `Home and an open chat that want the same turn share one recap`(): Unit = runBlocking {
        val asked = AtomicInteger()
        val go = CompletableDeferred<Unit>()
        // After the turn came a silent one, which only the newest recap is told of.
        val now = compacted(state(2), 2)
        val recaps = SmartRecaps(folder, scope, { now }) { _, _, _ -> asked.incrementAndGet(); go.await(); "Fixed it." }
        recaps.want(thread, now, "r1")
        until("asked") { asked.get() == 1 }
        recaps.wantNewest(thread, 300_000)
        delay(100)
        assertEquals(1, asked.get())
        go.complete(Unit)
        until("both have it") { recaps.newest(thread, 300_000) == "Fixed it." && recaps.of(thread, "r1") == "Fixed it." }
        assertEquals(1, asked.get())
    }

    @Test
    fun `a recap that was refused because the feature went off is not given up for good`(): Unit = runBlocking {
        val asked = AtomicInteger()
        val recaps = SmartRecaps(folder, scope, { state(1) }) { _, _, _ -> asked.incrementAndGet(); throw SmartOff("off") }
        recaps.want(thread, state(1), "r0")
        until("asked") { asked.get() == 1 }
        delay(50)
        val failed = SmartRecaps::class.java.getDeclaredField("failed").apply { isAccessible = true }.get(recaps) as Map<*, *>
        assertTrue((failed.values.single() as Long) < Long.MAX_VALUE)
    }

    @Test
    fun `a thread that can't be read now writes nothing`(): Unit = runBlocking {
        val asked = AtomicInteger()
        val recaps = SmartRecaps(folder, scope, { throw IOException() }) { _, _, _ -> asked.incrementAndGet(); "x" }
        recaps.wantNewest(thread, 100_000)
        delay(100)
        assertEquals(0, asked.get())
        assertNull(recaps.newest(thread, 100_000))
    }

    /** What a compaction leaves behind: a message, the compaction and a checkpoint, and no reply. */
    private fun compacted(before: ThreadState, run: Int) = before.copy(
        runs = before.runs + Run("r$run", run.toLong(), "completed", requestedAt = 0, completedAt = (run + 1) * 100_000L),
        items = before.items + listOf("user_message", "compaction", "checkpoint").mapIndexed { at, type -> item("$type$run", type, run, 0).copy(ordinal = run * 10L + at, text = if (at == 0) "/compact" else null) },
    )

    @Test
    fun `a recap survives a compaction after it, and is written once`(): Unit = runBlocking {
        val written = AtomicInteger()
        var now = compacted(state(2), 2)
        fun recaps() = SmartRecaps(folder, scope, { now }) { _, turn, _ -> written.incrementAndGet(); "Recap of ${turn.runId}" }
        val first = recaps()
        first.wantNewest(thread, 300_000)
        until("written") { first.newest(thread, 300_000) == "Recap of r1" }
        // Another one, long after.
        now = compacted(now, 9)
        assertNull(first.newest(thread, 1_000_000))
        first.wantNewest(thread, 1_000_000)
        until("still stands") { first.newest(thread, 1_000_000) == "Recap of r1" }
        awaitWrites()
        val again = recaps()
        until("read back") { again.newest(thread, 1_000_000) == "Recap of r1" }
        assertEquals(1, written.get())
    }

    @Test
    fun `without recaps the last reply is read, until another turn ends`(): Unit = runBlocking {
        val recaps = SmartRecaps(folder, scope, { compacted(state(2), 2) }) { _, _, _ -> error("no agent is asked") }
        recaps.wantReply(thread, 300_000)
        until("read") { recaps.reply(thread, 300_000) == "assistant_message 1" }
        assertNull(recaps.reply(thread, 400_000))
    }

    @Test
    fun `a turn that a finished background task started gets one too`(): Unit = runBlocking {
        val before = state(1)
        val now = before.copy(
            runs = before.runs + Run("r1", 1, "completed", requestedAt = 0, completedAt = 200_000),
            items = before.items + listOf("notification", "command_execution", "dynamic_tool", "reasoning", "assistant_message").mapIndexed { at, type -> item("$type-1", type, 1, 0).copy(ordinal = 10L + at) },
        )
        val recaps = SmartRecaps(folder, scope, { now }) { _, turn, _ -> "${turn.prompt} / ${turn.startedBy} / ${turn.reply}" }
        recaps.wantNewest(thread, 200_000)
        until("written") { recaps.newest(thread, 200_000) != null }
        assertEquals("user_message 0 / itself, after background work finished / assistant_message 1", recaps.newest(thread, 200_000))
    }
}
