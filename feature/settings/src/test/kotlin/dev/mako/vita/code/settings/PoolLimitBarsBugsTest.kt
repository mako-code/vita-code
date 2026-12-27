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
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h568dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PoolLimitBarsBugsTest {
    @Test fun `a narrow pool draws even when the pace marks no longer fit`() {
        val week = window("secondary", "weekly", "Weekly", 29, 10080, 7_200_000L)
        val providers = (1..25).map { account("id$it", "codex", "Account $it", "/home/$it", "test$it@example.com", "Pro", week) }
        val page = StrandPage(prepare = { only(*providers.toTypedArray()) }) { UsageAccountPage("${PoolKey}codex", null) }
        try {
            page.ready()
            assertTrue(page.semantics.semanticsOwner.getAllSemanticsNodes(false).any { it.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == "Weekly" })
            page.picture().recycle()
        } finally {
            page.end()
        }
    }
}
