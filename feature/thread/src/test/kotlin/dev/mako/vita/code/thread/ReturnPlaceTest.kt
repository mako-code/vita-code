package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.data.ReadLine
import dev.mako.vita.code.data.ReadPlace
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ThreadState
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
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReturnFarTest : ReturnStage() {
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
