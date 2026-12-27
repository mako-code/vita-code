package dev.mako.vita.code.thread

import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.code.thread.Script.Companion.Folder
import dev.mako.vita.protocol.CheckpointFile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        begin(Script.shell(), script.state(), ThreadPhase.Live)
        // The list grows from the bottom. Both labels can be in semantics while the
        // upper chip is still clipped to zero height by the opening viewport.
        val actions = listOf("Theme.kt", "Checks passed")
        var height = 0
        val ready = waitFor {
            val next = host.requestMap?.scroll?.list?.layoutInfo?.viewportSize?.height ?: return@waitFor false
            val settled = next > 0 && next == height
            height = next
            settled && actions.all { places(it).lastOrNull()?.isEmpty == false }
        }
        assertTrue("Result actions did not appear: ${actions.associateWith(::places)}", ready)
        val lines = host.requestMap!!.model.view.value.lines
        val blocks = lines.filterIsInstance<Line.Block>()
        val edges = blocks.map { lines.answerEdges(lines.indexOf(it), it) }
        assertEquals(AnswerEdges.Single, edges.first())
        assertEquals(AnswerEdges.Start, edges[1])
        assertEquals(AnswerEdges.End, edges.last())
        val file = places("Theme.kt").last()
        val check = places("Checks passed").last()
        assertTrue("$file vs $check", file.bottom <= check.top || file.right <= check.left)
        assertTrue("$file vs $check", listOf(file, check).all {
            it.width > 0 && it.height > 0 && it.left >= 0 && it.right <= root.width && it.top >= 0 && it.bottom <= root.height
        })
        shot("chat-large")
        tap("Checks passed")
        shot("chat-large-log")
        assertTrue(words().toString(), sees { "gradlew" in it })
    }
}
