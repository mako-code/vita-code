package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h320dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AboutPagesBugsTest {
    @Test fun `the license is reachable below its details in split screen`() {
        val page = StrandPage(font = 2f) { LicensesPage("Accompanist", null) }
        try {
            page.ready()
            fun notice() = page.nodes().first { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { "Copyright The Android Open Source Project" in it.text } }
            val scroll = page.nodes().last { SemanticsActions.ScrollBy in it.config }
            scroll.config[SemanticsActions.ScrollBy].action!!(0f, 1600f)
            page.turn(60)
            assertTrue("license text is visible", notice().boundsInRoot.height > 0)
        } finally {
            page.end()
        }
    }
}
