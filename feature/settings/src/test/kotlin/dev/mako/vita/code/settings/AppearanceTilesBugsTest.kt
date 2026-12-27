package dev.mako.vita.code.settings

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "de-w320dp-h568dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppearanceTilesBugsTest {
    @Test fun `the wallpaper color choice shows its whole name in large type`() {
        val wallpaper = R.string.settings_tint_wallpaper
        val page = StrandPage(font = 2f) {
            Tiles(null, listOf(wallpaper, R.string.settings_tint_steel), wallpaper, { stringResource(it) }, onChoose = {}) { _, _ -> }
        }
        page.ready()
        val name = page.root.resources.getString(wallpaper)
        val node = page.semantics.semanticsOwner.getAllSemanticsNodes(false).single {
            it.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == name
        }
        val layout = ArrayList<TextLayoutResult>().also { node.config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single()
        assertFalse(name, layout.hasVisualOverflow)
        page.end()
    }
}
