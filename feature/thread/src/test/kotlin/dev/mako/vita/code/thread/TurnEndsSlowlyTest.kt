package dev.mako.vita.code.thread

import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val Answer = "The list was made anew with every message."
private const val Late = "Then it is smooth."

/** A turn ends while the phone needs long for each picture. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TurnEndsSlowlyTest {
    private val stage by lazy { ThreadStage() }

    @After fun close() = stage.end()

    private fun chat(reply: String, finished: Boolean) = Script().apply {
        turn("Why does it stutter?")
        ran("rg move")
        say("Tracing the layout.\n\n" + "The answer before it. ".repeat(11))
        ran("rg place")
        say(reply)
        if (finished) done()
    }.state()

    @Test fun `a visible single paragraph moves smoothly when the steps fold`() = with(stage) {
        val reply = "Final answer. " + "The list stays in place. ".repeat(9).trimEnd()
        show(Script.shell(), chat(reply, finished = false))
        turn(500)
        val before = wordPlaces(listOf(reply)).single().top
        state(chat(reply, finished = true), wait = 0)
        val tops = List(72) {
            frame()
            wordPlaces(listOf(reply)).single().top
        }
        val travel = before - tops.last()
        val jump = (listOf(before) + tops).zipWithNext { a, b -> abs(a - b) }.max()
        assertTrue("the steps folded", words().any { it.startsWith("Worked for") })
        assertTrue("the answer moved up", travel > 0f)
        assertTrue("moved $jump of $travel in one frame", jump < travel / 3)
    }

    @Test fun `the last paragraph travels with its reply while the steps fold`() = with(stage) {
        val first = "First paragraph. " + "The list stays in place. ".repeat(8).trimEnd()
        val second = "Second paragraph. " + "The next line follows here. ".repeat(9).trimEnd()
        val paragraphs = listOf(first, second)
        val reply = paragraphs.joinToString("\n\n")
        show(Script.shell(), chat(reply, finished = false))
        turn(500)
        val before = wordPlaces(paragraphs)
        assertEquals(2, before.size)
        state(chat(reply, finished = true), wait = 0)
        repeat(72) { at ->
            frame()
            val pair = wordPlaces(paragraphs)
            assertEquals("both paragraphs are visible in frame $at", 2, pair.size)
            assertTrue("paragraphs overlap in frame $at: $pair", pair.first().bottom <= pair.last().top)
        }
        assertTrue("the steps folded", words().any { it.startsWith("Worked for") })
        assertTrue("the answer moved up", wordPlaces(paragraphs).first().top < before.first().top)
    }

    @Test fun `the conversation stays in sight when a turn ends, however long a picture takes`() = with(stage) {
        for (slow in listOf(0L, 20, 45, 90)) {
            fun chat(over: Boolean) = Script().apply { turn("Why does it stutter?"); ran("rg -n toRow home"); say(Answer); if (over) done() }.state()
            show(Script.shell(), chat(over = false))
            assertTrue("${words()}", sees(Answer)); turn(700)
            val before = places(Answer).single().top
            state(chat(over = true), wait = 0)
            val tops = ArrayList<Float?>()
            repeat(40) { Thread.sleep(slow); frame(); tops += places(Answer).singleOrNull()?.top }
            assertTrue("$slow ms: the turn is over, ${words()}", words().any { it.startsWith("Worked for") })
            // The line that says how long it worked makes room for itself, and that is all that moves the answer.
            val wrong = (listOf<Float?>(before) + tops).zipWithNext().count { (was, now) -> was == null || now == null || abs(now - was) > 20 }
            assertEquals("$slow ms: pictures in which the answer was gone or went far, from $before on: $tops", 0, wrong)
        }
    }

    /** The connection is back, and the turn is over before the phone has drawn what it was told first. */
    @Test fun `it stays in sight when the turn ends before the last lines were drawn`() = with(stage) {
        for (slow in listOf(0L, 45)) {
            fun chat(over: Boolean) = Script().apply {
                turn("What does it cost?"); say("Little."); done()
                turn("And then?"); say(Late); done()
                turn("Why does it stutter?"); say(Answer); if (over) done()
            }.state()
            // The turn in the middle is told of late. It stands above the answer, which is another number in the list from then on.
            show(Script.shell(), chat(over = false).run { copy(runs = runs.filter { it.id != "r2" }, items = items.filter { it.runId != "r2" }, rows = rows.filter { it.item.runId != "r2" }, messages = messages.filter { it.runId != "r2" }) })
            assertTrue("${words()}", sees(Answer)); turn(700)
            // Both within one picture, as when the connection is back.
            state(chat(over = false), wait = 0); Thread.sleep(150)
            state(chat(over = true), wait = 0); Thread.sleep(150)
            // How far below the turn before it the answer stands. The room that turn takes when it comes in moves both.
            val apart = ArrayList<Float?>()
            repeat(60) { Thread.sleep(slow); frame(); if (places(Late).isNotEmpty()) apart += places(Answer).singleOrNull()?.let { it.top - places(Late).last().bottom } }
            assertTrue("$slow ms: the lines came, ${words()}", apart.size > 40)
            // One row between them goes when the turn is over, and nothing else does.
            assertEquals("$slow ms: pictures in which the answer was gone or far from its place, $apart", 0, apart.count { it == null || abs(it - apart.last()!!) > 200 })
        }
    }
}
