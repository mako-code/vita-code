package dev.mako.vita.code.review

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.review.pull.ReviewerByName
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-land-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PullSheetsBugsTest {
    @Test
    fun `a reviewer request can be taken back above the keyboard`() = OnePage().use { page ->
        page.show {
            Box { Box(Modifier.height(180.dp)) { ReviewerByName(true, { _, _ -> null }) {} } }
        }
        val root = page.views().filterIsInstance<RootForTest>().single()
        fun button() = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).first {
            it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == "Take back a request" } == true
        }
        generateSequence(button()) { it.parent }.firstNotNullOfOrNull {
            it.config.getOrNull(SemanticsActions.ScrollBy)?.action
        }?.invoke(0f, 2000f)
        page.frames()
        val bounds = button().boundsInRoot
        assertTrue("Take back a request at $bounds", bounds.height >= 48 * page.app.resources.displayMetrics.density - 1)
    }
}
