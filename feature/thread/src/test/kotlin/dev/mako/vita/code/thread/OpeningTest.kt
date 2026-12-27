package dev.mako.vita.code.thread

import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.protocol.HistoryGap
import dev.mako.vita.protocol.ThreadState
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A conversation that nobody touches stands at its end, in whatever order its parts come in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpeningTest {
    private val stage by lazy { ThreadStage() }

    @After fun close() = stage.end()

    private fun Random.words(most: Int) = List(nextInt(1, most)) { listOf("the list", "holds still", "while older", "turns come", "in above it", "and nobody", "touches it").random(this) }.joinToString(" ")

    /** Turns as an agent makes them: long and short answers, steps, code, and one that still goes on. */
    private fun script(random: Random, turns: Int) = Script().apply {
        repeat(turns) { turn ->
            turn("Question $turn ${random.words(12)}")
            repeat(random.nextInt(0, 5)) {
                if (random.nextBoolean()) say("Between $turn.$it ${random.words(40)}") else ran("tools/step.sh $turn $it", "Step $turn.$it")
            }
            if (random.nextInt(4) == 0) say("```kotlin\n" + List(random.nextInt(2, 14)) { "val line$it = $turn" }.joinToString("\n") + "\n```")
            say("Answer $turn ${random.words(120)}")
            done()
        }
        turn("The last question")
        repeat(random.nextInt(1, 30)) { if (random.nextInt(3) == 0) say("On the way $it ${random.words(60)}") else ran("tools/now.sh $it", "Now $it") }
    }

    private fun ThreadState.window(from: Int, to: Int = rows.size, more: Boolean = true): ThreadState {
        val kept = rows.subList(from.coerceIn(0, to), to)
        val ids = kept.mapTo(HashSet()) { it.item.id }
        return copy(rows = kept, items = items.filter { it.id in ids }, historyCursor = "older".takeIf { more && from > 0 }, partial = more && from > 0)
    }

    private fun open(seed: Int): String? = with(stage) {
        val random = Random(seed)
        val whole = script(random, random.nextInt(3, 26))
        val told = ArrayList<String>()
        fun wait() { val frames = random.nextInt(0, 45); told += "$frames frames"; repeat(frames) { frame() } }
        var full = whole.state()
        val size = full.rows.size
        // What the phone kept from last time is older than what the computer says now.
        val behind = random.nextInt(0, 12).coerceAtMost(size - 2)
        val saved = full.window(size - behind - random.nextInt(4, 300), size - behind, more = false).copy(sequence = -1, live = false)
        told += "saved ${saved.rows.size} rows, $behind behind"
        begin(Script.shell(), saved, ThreadPhase.Saved)
        wait()
        // The computer sends the newest part, now and then with the prompt of the turn in front and a gap behind it.
        var from = size - random.nextInt(3, 80)
        var next = full.window(from)
        val prompt = full.rows.indexOfLast { it.item.type == "user_message" }
        val gap = random.nextInt(3) == 0 && from > prompt + 1
        if (gap) next = next.copy(rows = listOf(full.rows[prompt]) + next.rows, items = listOf(full.rows[prompt].item) + next.items, gaps = listOf(HistoryGap(full.rows[from].sourceItemId, full.rows[from].item.ordinal, full.rows[prompt].item.ordinal, "gap")))
        told += "snapshot from $from of $size${if (gap) " with a gap" else ""}"
        phase(ThreadPhase.Live); state(next, wait = 0)
        repeat(random.nextInt(2, 8)) {
            wait()
            when (random.nextInt(4)) {
                0 -> { whole.say("Newer $it ${random.words(90)}"); told += "an answer" }
                1 -> { whole.ran("tools/more.sh $it", "More $it", status = if (random.nextBoolean()) "running" else "completed"); told += "a step" }
                else -> { from = (from - random.nextInt(5, 90)).coerceAtLeast(0); told += "older, from $from" }
            }
            full = whole.state()
            state(full.window(from), wait = 0)
        }
        turn(900)
        val away = say(R.string.thread_jump_to_latest) in words()
        if (away) "seed $seed: $told\n  ${words().takeLast(14)}" else null
    }

    @Test fun `it opens at its end and stays there`() {
        val seeds = System.getenv("VITA_SEEDS")?.toInt() ?: 12
        val lost = (1..seeds).mapNotNull(::open)
        assertEquals("${lost.size} of $seeds are not at the end:\n${lost.joinToString("\n")}", 0, lost.size)
    }
}
