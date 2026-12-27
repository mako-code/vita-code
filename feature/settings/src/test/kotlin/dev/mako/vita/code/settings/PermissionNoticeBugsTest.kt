package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PermissionNoticeBugsTest {
    @Test fun `a long computer name leaves both permission actions visible at large type`() {
        val page = StrandPage(font = 2f) { PermissionNotice("Office computer ".repeat(6), {}) {} }
        page.ready()
        val nodes = page.semantics.semanticsOwner.getAllSemanticsNodes(false)
        for (label in listOf("Pair again", "Not now")) {
            val node = nodes.single { it.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == label }
            assertTrue(label, node.size.height > 0 && node.boundsInRoot.height >= node.size.height - 1)
        }
        page.end()
    }
}
