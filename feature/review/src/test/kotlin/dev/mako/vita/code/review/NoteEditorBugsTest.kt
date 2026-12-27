package dev.mako.vita.code.review

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import dev.mako.vita.code.review.code.NoteEditor
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NoteEditorBugsTest {
    @Test
    fun largeTextLeavesRoomToSaveAComment() = OnePage().use { page ->
        var saved = false
        val save = say(R.string.review_comment_action)
        page.show {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                NoteEditor("note", {}, "", save, { saved = true }, {}, other = say(R.string.review_add_picture))
            }
        }
        val nodes = page.views().filterIsInstance<RootForTest>().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
        val label = nodes.first { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == save } }
        assertTrue("save label: ${label.boundsInRoot}", label.boundsInRoot.width >= 48f)
        page.tap(save)
        assertTrue(saved)
    }
}
