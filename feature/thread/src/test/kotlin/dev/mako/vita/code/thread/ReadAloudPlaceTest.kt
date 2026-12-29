package dev.mako.vita.code.thread

import android.app.Application
import androidx.compose.runtime.MutableState
import dev.mako.vita.protocol.MdBlock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Where the page goes while an answer is read aloud. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReadAloudPlaceTest {
    private val stage = ThreadStage()
    @After fun close() = stage.end()

    @Suppress("UNCHECKED_CAST")
    private fun ReadAloud.set(field: String, value: Any?) { (javaClass.getDeclaredField("$field\$delegate").apply { isAccessible = true }.get(this) as MutableState<Any?>).value = value }

    @Test fun `returning to words inside a collapsed file shows the spoken slice`() = with(stage) {
        val code = (1..800).joinToString("\n") { "val row$it = $it" }
        show(Script.shell(), Script().apply { turn("Code"); say("```kotlin\n$code\n```"); done() }.state())
        assertTrue(sees("Show all 800 lines"))
        val line = FeedModel(host).view.value.lines.filterIsInstance<Line.Block>().single { "row601" in it.block.plainText }
        graph.aloud.set("messageId", line.messageId)
        graph.aloud.set("block", line.block)
        graph.aloud.jumpBack()
        assertTrue("the spoken line is visible", sees { "row601" in it })
        turn(500)
        assertTrue(words().any { "row601" in it })
    }

    @Test fun `a closed section above does not lead it further down`() = with(stage) {
        val hidden = (1..25).joinToString("\n\n") { "Hidden $it." }
        val parts = (1..30).joinToString("\n\n") { "Part $it goes on for a while, so that a few of them fill the whole page and more than that, and then some." }
        show(Script.shell(), Script().apply { turn("Tell me"); say("<details><summary>More</summary>\n\n$hidden\n\n</details>"); done(); turn("And now"); say(parts); done() }.state())
        val line = FeedModel(host).view.value.lines.first { it is Line.Block && it.block.plainText.startsWith("Part 8 ") } as Line.Block
        graph.aloud.set("messageId", line.messageId)
        graph.aloud.set("block", line.block as MdBlock)
        graph.aloud.jumpBack()
        turn(2_500)
        val place = places(line.block.plainText).single()
        assertTrue("$place of ${root.height}", place.top > root.height * 0.2f && place.bottom < root.height * 0.7f)
        assertEquals(null, graph.aloud.away)
    }
}
