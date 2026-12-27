package dev.mako.vita.code.review

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.review.start.StartFrame
import dev.mako.vita.code.review.start.StartScope
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.theme.Vita
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-land-mdpi")
class StartBugsTest {
    @Test
    fun `the issue can be reached with the keyboard up in landscape`() = OnePage().use { page ->
        page.show {
            Box(Modifier.padding(bottom = 191.dp)) {
                StartFrame("Issues", "bug", {}, choices = {
                    Segments(listOf("All", "Assigned", "Yours"), 0) {}
                    StartScope("Project", true) {}
                }) { item { Text("Matching issue", Vita.type.row, Modifier.height(56.dp)) } }
            }
        }
        fun nodes() = page.views().filterIsInstance<RootForTest>().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
        val list = nodes().first { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
        assertTrue("List at ${list.boundsInRoot}", list.boundsInRoot.height >= 48)
        list.config[SemanticsActions.ScrollBy].action!!(0f, 500f)
        page.frames()
        val issue = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Matching issue" } == true }
        assertTrue("Issue at ${issue?.boundsInRoot}", issue != null && issue.boundsInRoot.intersect(list.boundsInRoot).height >= 48)
    }
}
