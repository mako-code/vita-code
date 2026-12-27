package dev.mako.vita.code.thread

import android.app.Application
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.mako.vita.code.ui.MdMark
import dev.mako.vita.code.ui.MdMarkKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What of a long message of one's own shows before it is opened. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LongMessageTest {
    private fun ThreadStage.sent(text: String) {
        show(Script.shell(), Script().apply { turn(text); say("Fine."); done() }.state())
        assertTrue("${words()}", sees("Show full message"))
    }

    @Test
    fun `it shows its beginning, also without an empty line in it`() {
        val stage = ThreadStage()
        try {
            fun begun(text: String): String = stage.words().single { it.length > 60 && text.startsWith(it.trimEnd()) }
            val spoken = (1..90).joinToString(" ") { "This is sentence number $it of what was dictated." }
            stage.sent(spoken)
            val short = begun(spoken)
            assertTrue("${short.length} letters", short.length in 500..720)
            stage.tap("Show full message")
            assertTrue("all of it", spoken in stage.words())

            val log = (1..150).joinToString("\n") { "step $it is ok" }
            stage.sent(log)
            val lines = begun(log).lines()
            assertTrue("${lines.size} lines", lines.size in 10..24)
            assertEquals("whole lines", "step ${lines.size} is ok", lines.last())

            // A message that was short enough in its parts looks as it did.
            val parts = (1..9).map { "Part $it ${"word ".repeat(20).trim()}" }
            stage.sent(parts.joinToString("\n\n"))
            for (part in parts.take(6)) assertTrue(part, part in stage.words())
            assertTrue(parts[6] !in stage.words())

            val rows = (1..28).map { "| the file with the number $it | it has $it lines more than before |" }
            stage.sent("| File | Lines |\n| --- | --- |\n" + rows.joinToString("\n"))
            assertTrue("${stage.words()}", "the file with the number 1" in stage.words())
            assertTrue("a table is shortened too", "the file with the number 28" !in stage.words())
            stage.tap("Show full message")
            assertTrue("all of it", "the file with the number 28" in stage.words())

            stage.showsWhatIsFound(spoken)
        } finally {
            stage.end()
        }
    }

    /** What is looked for can stand past the beginning. */
    private fun ThreadStage.showsWhatIsFound(text: String) {
        sent(text)
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            val model = FeedModel(host)
            scope.launch { model.run(RuntimeEnvironment.getApplication(), colors) }
            fun line() = model.view.value.lines.filterIsInstance<Line.Sent>().firstOrNull()
            repeat(200) { if (line() == null) turn(30) }
            val line = line()!!
            var found by mutableStateOf(emptyList<MdMark>())
            fun look(words: String, kind: MdMarkKind) { val at = text.indexOf(words); found = listOf(MdMark(at, at + words.length, kind)); turn(200) }
            val turns = TurnActs(host, model, FeedScroll(LazyListState())) { it() }
            over = { SentRow(host, line, open = false, found, { }, turns, Modifier) }
            look("number 3 of", MdMarkKind.FoundActive)
            assertTrue("a hit in the beginning opens nothing", text !in words())
            look("number 80 of", MdMarkKind.Found)
            assertTrue("nor does one that is not looked at", text !in words())
            look("number 80 of", MdMarkKind.FoundActive)
            assertTrue("one further down is there to see", text in words())
        } finally {
            scope.cancel()
        }
    }
}
