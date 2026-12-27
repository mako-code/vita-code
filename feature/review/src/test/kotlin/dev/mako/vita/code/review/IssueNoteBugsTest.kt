package dev.mako.vita.code.review

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.review.issue.CommentByline
import dev.mako.vita.protocol.review.Actor
import dev.mako.vita.protocol.review.IssueComment
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi")
class IssueNoteBugsTest {
    @Test
    fun `an internal note moves below its author at large text sizes`() = OnePage().use { page ->
        val comment = IssueComment("1", Actor("author"), createdAt = System.currentTimeMillis(), internal = true)
        page.show {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
                Column(Modifier.padding(24.dp)) { CommentByline(comment) }
            }
        }
        val nodes = page.views().filterIsInstance<RootForTest>().single().semanticsOwner.getAllSemanticsNodes(false)
        fun bounds(word: String) = nodes.first { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == word } == true }.boundsInRoot
        assertTrue(bounds(say(R.string.review_internal_note)).top >= bounds("author").bottom)
    }
}
