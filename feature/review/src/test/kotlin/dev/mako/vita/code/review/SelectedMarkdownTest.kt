package dev.mako.vita.code.review

import androidx.compose.foundation.text.selection.SelectionState
import dev.mako.vita.code.review.file.MarkdownText
import dev.mako.vita.protocol.parseMarkdown
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

/** Words of a Markdown file can be taken out of its preview. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SelectedMarkdownTest {
    @Test
    fun `the preview gives its words and not how they are written`() = OnePage().use { page ->
        // What shows a selection asks for picture after picture.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val selection = SelectionState()
        page.show { MarkdownText(parseMarkdown("# Notes\n\nWhat we **found** out."), selection = selection) }
        selection.selectAll()
        page.frames()
        assertEquals(listOf("Notes", "What we found out."), selection.selectedTexts.map { it.text })
    }
}
