package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.data.ReadLine
import dev.mako.vita.code.data.ReadPlace
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.forNextTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal val ReturnBegan = System.currentTimeMillis() - 600_000
internal fun answerPart(answer: Int, at: Int) = "Answer $answer, part $at. Two rows of the list were drawn again for every new message, and now each keeps its own state."

/** Turns with long answers. The last one can still go on. */
internal fun longChat(turns: Int, works: Boolean = false, parts: Int = 14): ThreadState = Script(ReturnBegan).apply {
    for (turn in 1..turns) {
        turn("Question $turn")
        if (turn < turns || !works) say((1..parts).joinToString("\n\n") { answerPart(turn, it) }).also { done() } else ran("tools/measure.sh", "Measure it", status = "running")
    }
}.state()

/** The list as the computer has it once a turn is over that was looked at last at [visited]. */
internal fun listOver(state: ThreadState, visited: Long, live: Boolean = true): Shell = Script.shell().let { shell ->
    val run = state.runs.last()
    shell.copy(live = live, threads = shell.threads.mapValues { (_, one) -> one.copy(lastVisitedAt = visited, latestRunId = run.id, latestRunCompletedAt = run.completedAt, status = "completed") })
}

internal const val Latest = "Jump to latest"

/** The upper edge of the conversation. */
internal const val ReturnTop = 64 * 2.625f

internal fun ThreadStage.top(): Pair<String, Float> = (1..6).flatMap { a -> (1..40).map { answerPart(a, it) } }.flatMap { words -> places(words).map { words to it.top } }.filter { it.second > ReturnTop }.minBy { it.second }

abstract class ReturnStage {
    internal val stage = ThreadStage()
    @After fun close() = stage.end()

    /** Leaves the chat, and opens it as somebody does who comes from the list. */
    internal fun ThreadStage.again(shell: Shell, state: ThreadState, before: ThreadState? = null, place: ReadPlace? = graph.places.of(host.environmentId, "t")) {
        val last = host.environmentId
        begin(shell, ThreadState(), ThreadPhase.Opening)
        // Every conversation of the stage has a computer of its own.
        assertTrue(last != host.environmentId)
        if (place != null) graph.places.keep(host.environmentId, "t", place)
        if (before != null) { phase(ThreadPhase.Saved); state(before.copy(live = false), wait = 600) }
        phase(ThreadPhase.Live); state(state, wait = 0)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReturnToPlaceTest : ReturnStage() {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun `the empty opening state never throttles the first page, while later bursts are paced`() = runTest {
        stage.begin(Script.shell(), ThreadState(), ThreadPhase.Opening)
        val seen = mutableListOf<Long>()
        val collect = launch { stage.host.paced.take(3).collect { seen += it.sequence } }
        runCurrent()
        val page = longChat(1)
        stage.state(page, wait = 0)
        runCurrent()
        assertEquals(listOf(-1L, page.sequence), seen)
        for (next in 1..3) {
            stage.state(page.copy(sequence = page.sequence + next), wait = 0)
            runCurrent()
        }
        assertEquals(2, seen.size)
        collect.join()
        assertEquals(page.sequence + 3, seen.last())
    }

    @Test fun `returning to an expanded file keeps it open when the next answer finishes`() = with(stage) {
        val code = (1..800).joinToString("\n") { "val row$it = $it" }
        fun example(complete: Boolean, file: String = code) = Script(ReturnBegan).apply {
            turn("Code")
            say("```kotlin\n$file\n```")
            done()
            turn("Compare the examples")
            say("The second example", streaming = !complete)
            if (complete) done()
        }.state()

        val running = example(false)
        show(Script.shell(), running)
        assertTrue(sees("Show all 800 lines"))
        tap("Show all 800 lines")
        assertTrue(sees("Show less"))
        scroll(-2_000f)
        val line = words().first { "val row" in it }
        val y = places(line).single().top
        reopen()
        assertTrue(sees(line))
        phase(ThreadPhase.Live)
        state(running)
        assertTrue("the live page keeps the expanded file", line in words())
        assertEquals(y, places(line).single().top, 2f)
        state(example(true).copy(sequence = 2))
        assertTrue("finishing the next answer keeps the previous file open", line in words())
        assertEquals(y, places(line).single().top, 2f)

        // A replacement may differ only outside the visible slice. Copy must use the new whole file.
        val changed = code.replace("val row800 = 800", "val row800 = 801")
        reopen()
        phase(ThreadPhase.Live)
        state(example(true, changed).copy(sequence = 3))
        val blocks = FeedModel(host).view.value.lines.filterIsInstance<Line.Block>()
        val first = blocks.first { it.block is MdBlock.Code }.block as MdBlock.Code
        assertEquals(changed, first.whole.text)
    }

    @Test fun `returning to the middle of an expanded file reopens it before landing`() = with(stage) {
        val code = (1..800).joinToString("\n") { "val row$it = $it" }
        val state = Script().apply { turn("Code"); say("```kotlin\n$code\n```"); done() }.state()
        val shell = listOver(state, Long.MAX_VALUE)
        show(shell, state)
        assertTrue(sees("Show all 800 lines"))
        val row = FeedModel(host).view.value.lines.filterIsInstance<Line.Block>().single { "row601" in it.block.plainText }
        val place = ReadPlace(lines = listOf(ReadLine(row.key, 100)), entry = row.messageId)
        again(shell, state, place = place)
        assertTrue("the saved slice is visible", sees { "row601" in it })
        turn(350)
        assertTrue("the reader stays there", words().any { "row601" in it })
    }

    @Test fun `a chat left half way opens there, without a picture of its end, and one left at its end at its end`() = with(stage) {
        val state = longChat(4); val shell = listOver(state, Long.MAX_VALUE)
        show(shell, state); assertTrue(sees(answerPart(4, 14)))
        assertEquals("a new one opens at its end", emptyList<String>(), words().filter { it == Latest })
        repeat(3) { scroll(-1_100f) }
        val before = top()
        assertFalse("somewhere further up: $before", before.first == answerPart(4, 14))
        val env = host.environmentId
        begin(Script.shell(), ThreadState(), ThreadPhase.Opening); turn(200)
        val kept = graph.places.of(env, "t")!!
        assertTrue("$kept", kept.lines.isNotEmpty())
        again(shell, state, place = kept)
        repeat(90) { frame(); assertTrue("its end is never shown", places(answerPart(4, 14)).isEmpty()) }
        assertEquals(before.first, top().first); assertEquals(before.second, top().second, 2f)
        assertTrue("with the way to the end", Latest in words())

        tap(Latest, wait = 1_800); assertTrue(places(answerPart(4, 14)).isNotEmpty())
        val end = host.environmentId
        begin(Script.shell(), ThreadState(), ThreadPhase.Opening); turn(200)
        assertEquals(emptyList<ReadLine>(), graph.places.of(end, "t")!!.lines)
        again(shell, state, place = graph.places.of(end, "t")); turn(1_200)
        assertTrue("whoever was at the end is there", places(answerPart(4, 14)).isNotEmpty()); assertFalse(Latest in words())
    }

    @Test fun `returning to older messages keeps them visible while a shorter disk copy catches up`() = with(stage) {
        val full = longChat(156, parts = 9)
        val shell = listOver(full, Long.MAX_VALUE)
        begin(shell, full, ThreadPhase.Live)
        val line = answerPart(1, 4)
        val place = ReadPlace(listOf(ReadLine("mi2#3", 200)), entry = "mi2", run = "r1", turn = full.runs.last().id, over = true)
        graph.places.keep(host.environmentId, "t", place)
        assertTrue("opened on the saved answer", sees(line))
        turn(400)
        val y = places(line).single().top
        reopen()
        assertTrue("the in-memory copy is readable before disk or network", sees(line))
        val tail = full.forNextTime().copy(live = false)
        assertTrue("the saved answer predates the disk window", tail.partial && tail.rows.none { it.item.messageId == "mi2" })
        phase(ThreadPhase.Saved)
        state(tail, wait = 500)
        assertEquals("the first server snapshot still needs the old entry", place.entry, host.session.reading)
        assertTrue("the newest page must not displace the saved answer", places(answerPart(156, 8)).isEmpty())
        assertTrue("the saved answer stays in sight", places(line).isNotEmpty())
        assertEquals(y, places(line).single().top, 2f)
        // The feed is prepared on a background dispatcher, independently of the frame clock.
        val feed = checkNotNull(host.requestMap).model.view
        val key = place.lines.single().key
        phase(ThreadPhase.Live)
        state(full, wait = 0)
        assertTrue("the full live history arrived", waitFor {
            val page = feed.value
            page.live && page.indexOf(key) != null && host.session.reading == null
        })
        frame()
        assertEquals(y, places(line).single().top, 2f)

        // A genuine removal on the computer must still replace the remembered copy.
        state(tail.copy(live = true, partial = false), wait = 0)
        assertTrue("the removed paragraph is gone", waitFor {
            val page = feed.value
            page.live && page.lines.isNotEmpty() && page.indexOf(key) == null && places(line).isEmpty()
        })
    }

    @Test fun `what was read that is not on the phone any more is waited for, and without it the end is shown`() = with(stage) {
        val state = longChat(4); val shell = listOver(state, Long.MAX_VALUE)
        val place = ReadPlace(listOf(ReadLine("mi2#3", 200)), entry = "mi2", run = "r1", turn = "r4", over = true)
        show(shell, state)
        // The phone has only the newest turn yet.
        val newest = state.copy(rows = state.rows.takeLast(2), items = state.items.takeLast(2), live = false)
        begin(shell, ThreadState(), ThreadPhase.Opening)
        graph.places.keep(host.environmentId, "t", place)
        phase(ThreadPhase.Saved); state(newest, wait = 700)
        assertTrue("its end is not shown first", places(answerPart(4, 14)).isEmpty())
        phase(ThreadPhase.Live); state(state, wait = 900)
        assertEquals(answerPart(1, 4), places(answerPart(1, 4)).singleOrNull()?.let { answerPart(1, 4) }); assertTrue(places(answerPart(4, 14)).isEmpty())
        // Of the next one the computer knows nothing any more.
        begin(shell, ThreadState(), ThreadPhase.Opening)
        graph.places.keep(host.environmentId, "t", place.copy(lines = listOf(ReadLine("gone#1", 0)), entry = "gone", run = null))
        phase(ThreadPhase.Live); state(state, wait = 0)
        assertTrue("the end after a while", sees(answerPart(4, 14))); turn(600); assertFalse(Latest in words())
    }
}
