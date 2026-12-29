package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.ui.MdMarkKind
import dev.mako.vita.protocol.MdBlock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Looking for words in what the user had written. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FindInMessageTest {
    private val stage = ThreadStage()
    private val scope = CoroutineScope(Dispatchers.Default)
    @After fun close() { scope.cancel(); stage.end() }

    @Test fun `a collapsed file has a bounded preview and a search reaches a hidden slice`() = with(stage) {
        val code = (1..800).joinToString("\n") { "val row$it = $it" }
        show(Script.shell(), Script().apply { turn("Code"); say("```kotlin\n$code\n```"); done() }.state())
        assertTrue(sees("Show all 800 lines"))
        val model = FeedModel(host)
        fun displayed() = model.view.value.listed().filterIsInstance<Line.Block>().mapNotNull { it.block as? MdBlock.Code }
        assertEquals("only the preview and its closing edge participate in layout", 2, displayed().size)
        val find = FindState(host, model).apply { start(); query = "row601" }
        val hit = scope.async { find.go(0) }
        assertTrue(waitFor { hit.isCompleted })
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        val key = hit.getCompleted()
        assertTrue(displayed().any { "row601" in it.code })
        val expanded = model.view.value
        assertTrue(expanded.listed().any { it.key == key })
        org.junit.Assert.assertSame("expanded code keeps the precomputed key index", expanded.lines, expanded.listed())
        assertTrue(find.marks[key].orEmpty().any { it.kind == MdMarkKind.FoundActive })
    }

    @Test
    @Config(qualifiers = "w411dp-h540dp-420dpi")
    fun `find shows the matched line near the end of a tall code slice`() = with(stage) {
        val code = (1..800).joinToString("\n") { "val row$it = $it" }
        show(Script.shell(), Script().apply { turn("Code"); say("```kotlin\n$code\n```"); done() }.state())
        tap("Smooth chats list")
        tap("Find")
        typeInFocusedField("row639")
        // The entire 40-line slice appears in semantics, even when the hit is below the viewport.
        assertTrue(sees { "val row639" in it })
        turn(1_200)
        assertTrue("the hit itself is in the viewport", visibleWord("row639"))
    }

    @Test fun `a word far down in a message is found, marked and in sight`() = with(stage) {
        val long = (1..12).joinToString("\n\n") { if (it == 1 || it == 11) "Paragraph $it is about the marmot." else "Paragraph $it is about nothing." }
        show(Script.shell(), Script().apply { turn(long); say("Yes."); done() }.state())
        val model = FeedModel(host)
        scope.launch { model.run(graph.context, colors) }
        val find = FindState(host, model).apply { start(); query = "marmot" }
        fun go(at: Int): String? {
            val line = scope.async { model.view.first { it.loaded }; find.go(at) }
            val end = System.currentTimeMillis() + 15_000
            while (!line.isCompleted && System.currentTimeMillis() < end) turn(30)
            @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
            return line.getCompleted()
        }
        val key = go(0)!!
        assertEquals("both are counted", 2, find.total)
        assertEquals(listOf(MdMarkKind.FoundActive, MdMarkKind.Found), find.marks.getValue(key).map { it.kind })
        assertTrue("the first can be seen as it is", key !in model.opened.value.steps)
        assertEquals(key, go(1))
        assertEquals(listOf(MdMarkKind.Found, MdMarkKind.FoundActive), find.marks.getValue(key).map { it.kind })
        val words = (model.view.value.lines.first { it.key == key } as Line.Sent).words
        assertEquals("each in its own paragraph", listOf(0, 10), words.indices.filter { find.marks.getValue(key).inBlock(words, it).isNotEmpty() })
        val mark = find.marks.getValue(key).inBlock(words, 10).single()
        assertEquals("marmot", words[10].plainText.substring(mark.start, mark.end))
        assertTrue("the message is open for the second", key in model.opened.value.steps)
    }
}
