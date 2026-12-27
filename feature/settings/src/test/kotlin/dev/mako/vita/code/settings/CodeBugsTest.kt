package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import dev.mako.vita.code.testing.json
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h568dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CodeBugsTest {
    @Test fun `disconnect fits beside or below the token link`() {
        val tracker = Tracker(json("""{"credential":{"helpUrl":"https://example.org"}}"""))
        val page = StrandPage(font = 2f) { TrackerForm(tracker, true, true) { _, _, _ -> } }
        try {
            page.ready()
            val disconnect = page.nodes().first { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "Disconnect" }
            }
            val lines = mutableListOf<TextLayoutResult>()
            disconnect.config[SemanticsActions.GetTextLayoutResult].action!!(lines)
            val text = lines.single()
            val last = text.lineCount - 1
            assertTrue("Disconnect is squeezed: ${disconnect.boundsInRoot}", !text.isLineEllipsized(last) && text.getLineEnd(last, visibleEnd = true) == "Disconnect".length)
        } finally { page.end() }
    }
}
