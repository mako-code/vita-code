package dev.mako.vita.code.review

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.review.pull.CommentSheet
import dev.mako.vita.code.review.pull.PullModel
import dev.mako.vita.code.review.pull.PullTarget
import dev.mako.vita.protocol.review.PullRef
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PullCommentBugsTest {
    @Test
    fun `a long rejection leaves room to post again`() = OnePage().use { page ->
        val model = PullModel(
            PullTarget("a", PullRef("p", null, "org/repo", 1)), null, true, true, false,
            Answer(), Answer(), Answer(), Answer(), null, null, false, false, mutableListOf(), page.graph, page, page.graph.scope,
        )
        ReviewStore.of(page.graph).sending("comment ${model.draftKey}").problem = "Comment rejected.\n".repeat(40)
        page.show { Box { Box(Modifier.height(300.dp)) { CommentSheet(model) {} } } }
        val nodes = page.views().filterIsInstance<RootForTest>().single().semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
        val button = nodes.first { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == "Post comment" } == true }
        assertTrue("Post comment at ${button.boundsInRoot}", button.boundsInRoot.height >= 48 * page.app.resources.displayMetrics.density - 1)
    }
}
