package dev.mako.vita.code.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.protocol.review.PeekFile
import dev.mako.vita.protocol.review.PeekKind
import dev.mako.vita.protocol.review.PeekLine
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DiffCardBugsTest {
    @Test fun `a short piece below a wide line leaves its end reachable`() {
        val app = RuntimeEnvironment.getApplication()
        Language.start(app, Prefs(File(app.filesDir, "prefs.json"), CoroutineScope(Dispatchers.Unconfined)))
        val lines = List(121) { PeekLine(PeekKind.Added, if (it == 39) "x".repeat(120) else "x") }
        val file = PeekFile("sample", lines.size, 0, lines)
        val room = Showroom(true) { Stand(false) { DiffCard(file, head = false) } }
        try {
            fun nodes() = room.root.semanticsOwner.getAllSemanticsNodes(false)
            nodes().single { SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].action!!()
            room.frames(8)
            nodes().first { SemanticsActions.ScrollBy in it.config && SemanticsProperties.VerticalScrollAxisRange in it.config }
                .config[SemanticsActions.ScrollBy].action!!(0f, 450f)
            room.millis(600)
            val ranges = nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange)?.maxValue?.invoke() }
            assertTrue("$ranges", ranges.size >= 2 && ranges.all { it > 0f })
        } finally {
            room.end()
        }
    }
}
