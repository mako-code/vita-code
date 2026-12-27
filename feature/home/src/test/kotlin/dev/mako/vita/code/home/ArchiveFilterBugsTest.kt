package dev.mako.vita.code.home

import androidx.compose.ui.geometry.Offset
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.mako.vita.code.ui.Route
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArchiveFilterBugsTest {
    @Test
    fun `the filter stays beside clear while typing at large size`() = HomeStage { ArchiveScreen(Route.Archive()) }.use { stage ->
        stage.font = 2f
        stage.press("Search archive")
        stage.type("a long search in the archive")
        val ime = WindowInsetsCompat.Type.ime()
        val height = (stage.root.height * 0.4f).toInt()
        ViewCompat.dispatchApplyWindowInsets(stage.root, WindowInsetsCompat.Builder().setInsets(ime, Insets.of(0, 0, 0, height)).setVisible(ime, true).build())
        stage.watch(500)
        stage.shot("archive-filter")
        val y = stage.places(Regex("Clear search")).getValue("Clear search") + 24f
        assertTrue((y + 25f) * stage.density < stage.root.height - height)
        stage.tap(Offset(320f - 12f - 25f, y))
        stage.watch(500)
        assertTrue(stage.words().toString(), stage.sees("Oldest first"))
    }
}
