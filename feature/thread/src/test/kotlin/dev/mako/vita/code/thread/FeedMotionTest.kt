package dev.mako.vita.code.thread

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import dev.mako.vita.protocol.BackgroundTask
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What moves in the conversation, picture by picture. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FeedMotionTest {
    private val stage by lazy { ThreadStage() }

    @After fun close() = stage.end()

    /** All in one, because Compose draws only for the first test of a process. */
    @Test fun `nothing jumps and no words lie on words`() {
        `more agents come in where there is room for them`()
        `steps open and fold without words on words`()
        `the last line leads to all that goes on`()
        `what runs after the turn has a line of its own`()
        `quick words give way to each other`()
        `the place somebody reads in a very long conversation never moves by itself`()
    }

    private fun Bitmap.part(place: Rect): IntArray {
        val wide = place.width.toInt()
        val high = place.height.toInt()
        return IntArray(wide * high).also { getPixels(it, 0, wide, place.left.toInt(), place.top.toInt(), wide, high) }
    }

    /** How many points differ clearly. */
    private fun differs(one: IntArray, other: IntArray) = one.indices.count { at ->
        fun far(shift: Int) = kotlin.math.abs((one[at] shr shift and 255) - (other[at] shr shift and 255))
        maxOf(far(0), far(8), far(16)) > 24
    }

    /** Whatever happens, the words [below] look on their way as they do at rest: nothing shines through them. */
    private fun ThreadStage.staysClear(name: String, below: String, act: () -> Unit) {
        rests(below)
        val rest = seen().part(places(below).single())
        act()
        val tops = LinkedHashSet<Int>()
        film(name, 110) {
            val place = places(below).singleOrNull() ?: return@film
            assertTrue("$name, picture $it: the row left the screen", place.height > 0f)
            tops += place.top.toInt()
            // Not where the page fades into the bar, or already out of sight.
            if (place.top < 200 || place.bottom > 1_700 || place.height.toInt() * place.width.toInt() != rest.size) return@film
            assertTrue("$name, picture $it: words lie on “$below” at ${place.top}", differs(rest, seen().part(place)) < rest.size / 100)
        }
        println("$name: $tops")
        assertTrue("$name: it made room, $tops", tops.size > 6)
        val steps = tops.zipWithNext { one, next -> next - one }
        assertTrue("$name: one way and never at once, $tops", (steps.all { it >= 0 } || steps.all { it <= 0 }) && steps.maxOf { kotlin.math.abs(it) } < 160)
        assertTrue("$name: it comes to rest, $tops", kotlin.math.abs(steps.last()) < 5)
    }

    /** Goes on until [words] stand still and look the same twice: a page that opens comes out of the dark first. */
    private fun ThreadStage.rests(words: String) {
        var before: Pair<Rect, IntArray>? = null
        repeat(60) {
            val place = places(words).single()
            val now = place to seen().part(place)
            val bright = now.second.any { (it shr 8 and 255) > 220 }
            if (bright && before?.let { it.first == place && it.second.contentEquals(now.second) } == true) return
            before = now
            turn(120)
        }
    }

    /** What the screen says once it says it. The rows above the end come in a moment after it. */
    private fun ThreadStage.waits(what: (String) -> Boolean): String {
        repeat(300) { words().singleOrNull(what)?.let { return it }; turn(30) }
        return words().single(what)
    }

    private fun agents() = Script().apply {
        turn("Look at everything at once")
        say("Four of them start now.")
        // Keep the line below the expanded cards in the viewport for every frame.
        repeat(4) { agent("Verify part ${it + 1}", null) }
        say("All four are running. Meanwhile I check it on the phone.")
        ran("git status --short", "Check what changed")
        ran("git diff", "Read the change")
        say("Nothing is left over.")
    }

    private fun `more agents come in where there is room for them`() = with(stage) {
        show(Script.shell(), agents().state())
        assertTrue("${words()}", sees("Nothing is left over."))
        val more = waits { "more agents" in it }
        staysClear("feed-agents-open", "All four are running. Meanwhile I check it on the phone.") { tap(more, wait = 0) }
        turn(900)
        val fewer = waits { "fewer agents" in it }
        staysClear("feed-agents-close", "All four are running. Meanwhile I check it on the phone.") { tap(fewer, wait = 0) }
    }

    private fun `steps open and fold without words on words`() = with(stage) {
        show(Script.shell(), agents().state())
        assertTrue("${words()}", sees("Nothing is left over."))
        val steps = waits { "2 commands" in it }
        staysClear("feed-steps-open", "Nothing is left over.") { tap(steps, wait = 0) }
        turn(900)
        staysClear("feed-steps-close", "Nothing is left over.") { tap(steps, wait = 0) }
    }

    private fun `the last line leads to all that goes on`() = with(stage) {
        val script = Script().apply { turn("Make it smooth"); say("I look for the cause."); read("/Users/me/Dev/pocket/ThreadList.kt", "running") }
        show(Script.shell(), script.state())
        val line = "Reading ThreadList.kt"
        assertTrue("${words()}", sees(line))
        assertTrue("the time stands at its end: ${words()}", words().any { Regex("\\d+m.*").matches(it) })
        shot("feed-live")
        tap(line, wait = 0)
        film("feed-now-open", 45)
        assertTrue("${words()}", sees("Now"))
        turn(500); goBack(wait = 0)
        film("feed-now-close", 45)
        turn(600)
        assertFalse(host.menus.isOpen)
        assertTrue(line in words())
        assertEquals("nothing for the box to say", null, host.doing?.takeIf { it.text !in words() && it.since == null })
    }

    private fun `what runs after the turn has a line of its own`() = with(stage) {
        val script = Script().apply { turn("Measure it"); say("It runs, and I tell you when it is done."); done() }
        show(Script.shell(listOf(BackgroundTask("b", command = "tools/measure.sh pixel --every 5", description = "Measure scrolling"))), script.state())
        assertTrue("${words()}", sees("Measure scrolling"))
        shot("feed-behind")
        tap("Measure scrolling", wait = 900)
        assertTrue("${words()}", sees("Now"))
    }

    private fun `quick words give way to each other`() = with(stage) {
        val script = Script().apply { turn("Make it smooth") }
        show(Script.shell(), script.state())
        assertTrue("${words()}", sees("Thinking"))
        script.apply { ran("tools/measure.sh pixel", "Measure scrolling on the Pixel", 1, "running") }
        state(script.state(), wait = 0)
        film("feed-words", 60)
    }

    private fun `the place somebody reads in a very long conversation never moves by itself`() = with(stage) {
        val script = Script().apply { repeat(1_500) { at -> turn("Question $at"); say("Answer $at. " + "Rows above it change their height. ".repeat(1 + at % 5)); ran("true $at"); done() }; turn("The newest question"); say("First words", streaming = true) }
        show(Script.shell(), script.state())
        assertTrue("${words()}", sees("The newest question"))
        scroll(-4_000f); turn(400)
        val held = words().filter { it.startsWith("Answer ") }.let { it[it.size / 2] }
        val place = places(held).single().top
        val base = script.state()
        fun streams(words: String, over: Boolean = false) = base.items.last().copy(text = words, streaming = !over, status = if (over) "completed" else "running").let { last ->
            base.copy(items = base.items.dropLast(1) + last, rows = base.rows.dropLast(1) + base.rows.last().copy(item = last), messages = base.messages.dropLast(1) + base.messages.last().copy(text = words))
        }
        for (more in 1..12) {
            state(streams("First words" + " and more of them".repeat(more * 6)), wait = 0)
            repeat(6) { frame(); assertEquals("while it streams, part $more", place, places(held).single().top, 0.5f) }
        }
        val over = streams("First words, and the last ones.", over = true).let { it.copy(runs = it.runs.dropLast(1) + it.runs.last().copy(status = "completed", completedAt = System.currentTimeMillis())) }
        state(over, wait = 0)
        repeat(60) { frame(); assertEquals("as the turn ends", place, places(held).single().top, 0.5f) }
        tap(words().first { it.startsWith(say(R.string.thread_jump_to_latest)) }, wait = 0)
        film("feed-to-end", 90)
        turn(600)
        assertTrue("${words()}", sees("First words, and the last ones."))
    }
}

/** The same with text at twice its size. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-320dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FeedLargeTest {
    private val hard = """
        Everything at once, with aVeryLongWordThatNobodyCouldEverBreakAnywhereWithoutAHyphenBecauseItIsOnlyOneWord in it.

        | Module | What it holds | Lines |
        | --- | --- | ---: |
        | `:protocol` | The socket, sessions and wire models | 12,480 |
        | `:core` | Theme, motion and shared controls | 28,110 |

        ```kotlin
        val answer = conversation.lines.filter { it is Line.Block && it.live }.joinToString(separator = "") { it.key }
        ```

        ${'$'}${'$'}\int_0^\infty e^{-x^2} dx = \frac{\sqrt{\pi}}{2}${'$'}${'$'}

        1. First, with `a/very/long/path/that/goes/on/and/on/ThreadList.kt`
           - and something inside it
        2. Second

        > Somebody said this, and it is long enough to take more than a line.
    """.trimIndent()

    private fun ThreadStage.reads(name: String) {
        show(Script.shell(), Script().apply { turn("Show me **everything** with aVeryLongWordThatNobodyCouldEverBreakAnywhere"); say(hard); done() }.state())
        assertTrue("${words()}", sees("Second")); turn(900); shot("read-$name-1")
        scroll(-900f); shot("read-$name-2"); scroll(-900f); shot("read-$name-3")
    }

    @Test fun `nothing is out of reach`() {
        val stage = ThreadStage(dark = false, font = 2f)
        try {
            with(stage) {
                show(Script.shell(), Script.working().state())
                turn(1_500); shot("large-1"); println("large: ${words()}")
                scroll(-700f); shot("large-2"); scroll(-700f); shot("large-3")
                reads("large")
            }
        } finally { stage.end() }
    }
}
