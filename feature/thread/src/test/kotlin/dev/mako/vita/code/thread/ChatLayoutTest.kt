package dev.mako.vita.code.thread

import dev.mako.vita.code.thread.Script.Companion.Folder
import dev.mako.vita.protocol.CheckpointFile
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-320dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatLayoutTest {
    private val stage = ThreadStage(false, 2f)
    @After fun close() = stage.end()

    @Test fun `large text on a compact screen keeps actions reachable and technical replies open`() = with(stage) {
        val script = Script().apply {
            turn("Check the theme")
            say("A short answer.")
            done()
            turn("Show me the fix")
            edited("$Folder/Theme.kt", Script.Diff, 2, 1)
            ran("./gradlew check")
            say("This is the new theme.\n\n```kotlin\nval theme = Vita.colors\n```")
            done(listOf(CheckpointFile("Theme.kt", additions = 2, deletions = 1)))
        }
        show(Script.shell(), script.state())
        assertTrue(words().toString(), sees("Checks passed"))
        val blocks = host.requestMap!!.model.view.value.lines.filterIsInstance<Line.Block>()
        val lines = host.requestMap!!.model.view.value.lines
        val edges = blocks.map { lines.answerEdges(lines.indexOf(it), it) }
        org.junit.Assert.assertEquals(AnswerEdges.Single, edges.first())
        org.junit.Assert.assertEquals(AnswerEdges.Start, edges[1])
        org.junit.Assert.assertEquals(AnswerEdges.End, edges.last())
        val file = places("Theme.kt").last()
        val check = places("Checks passed").last()
        assertTrue("$file vs $check", file.bottom <= check.top || file.right <= check.left)
        assertTrue("$file vs $check", listOf(file, check).all { it.width > 0 && it.height > 0 && it.left >= 0 && it.right <= root.width })
        shot("chat-large")
        tap("Checks passed")
        shot("chat-large-log")
        assertTrue(words().toString(), sees { "gradlew" in it })
    }
}
