package dev.mako.vita.code.review

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.review.issue.IssueEditFields
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.SheetBody
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-mdpi")
class IssueBugsTest {
    @Test
    fun `a long rejection leaves the description editable and Save in sight`() = OnePage().use { page ->
        page.show {
            Box(Modifier.padding(bottom = 228.dp)) {
                SheetBody("Edit description") {
                    IssueEditFields(false, "Draft", "Update failed.\n".repeat(40)) {}
                    Button("Save", Modifier.padding(top = 16.dp)) {}
                }
            }
        }
        val nodes = page.views().filterIsInstance<RootForTest>().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
        val field = nodes.first { it.config.getOrNull(SemanticsProperties.EditableText)?.text == "Draft" }
        val save = nodes.first { it.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Save" } == true }
        assertTrue("Description at ${field.boundsInRoot}", field.boundsInRoot.height >= 48)
        assertTrue("Save at ${save.boundsInRoot}", save.boundsInRoot.height > 0 && save.boundsInRoot.bottom <= 340)
        assertTrue(nodes.any { (it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 0 })
    }
}
