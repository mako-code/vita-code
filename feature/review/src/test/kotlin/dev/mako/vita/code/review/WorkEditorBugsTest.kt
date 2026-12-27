package dev.mako.vita.code.review

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.review.code.Written
import dev.mako.vita.code.review.work.WorkEditor
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkEditorBugsTest {
    @Test
    fun theLastPictureCanBeReachedAndRemoved() = OnePage().use { page ->
        val draft = page.graph.drafts.open("pictures")
        val written = Written { draft }
        written.pictures = (1..8).map { DraftFile(name = "$it.jpg", mimeType = "image/jpeg", sizeBytes = 1, file = "$it.jpg", image = true) }
        val menus = Menus()
        page.show { CompositionLocalProvider(LocalMenus provides menus) { WorkEditor(written, {}) { _, _ -> } } }
        fun nodes() = page.views().filterIsInstance<RootForTest>().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
        val row = nodes().first { it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null }
        row.config[SemanticsActions.ScrollBy].action!!(1000f, 0f)
        page.frames()
        val remove = say(R.string.review_remove_picture, "8.jpg")
        val last = nodes().first { remove in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
        assertTrue(last.boundsInRoot.width >= 48f)
        page.tap(remove)
        assertEquals(7, written.pictures.size)
    }
}
