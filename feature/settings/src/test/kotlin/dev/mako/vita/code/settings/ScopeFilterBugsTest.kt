package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScopeFilterBugsTest {
    @Test fun `every refusal can be read and the sheet can still be closed`() {
        val page = StrandPage { SaveFailures(rememberSettingsScope()) }
        try {
            val reason = "Save failed.\nAccess refused.\nReview permissions."
            SettingsScope.of(page.graph).failures.trySend((1..20).map { SaveFailure("Host $it", if (it == 20) reason else "Offline") })
            page.turn(30)
            fun row(name: String) = page.nodes().first { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == name } }
            assertTrue("Close is visible", row("Close").boundsInRoot.height > 0)
            page.nodes().first { SemanticsActions.ScrollBy in it.config }.config[SemanticsActions.ScrollBy].action!!(0f, 6000f)
            page.turn(60)
            assertTrue("last refusal", row("Host 20").boundsInRoot.height > 0)
            val message = page.semantics.semanticsOwner.getAllSemanticsNodes(false).first { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == reason }
            }
            val lines = ArrayList<TextLayoutResult>()
            message.config[SemanticsActions.GetTextLayoutResult].action!!(lines)
            assertTrue("the full reason", lines.single().lineCount >= 3 && message.boundsInRoot.height > 0)
            page.press("Close")
            assertNull(Nowhere.raised)
        } finally {
            page.end()
        }
    }
}
