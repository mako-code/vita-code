package dev.mako.vita.code.review

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.review.file.AudioView
import dev.mako.vita.code.review.file.PasswordPrompt
import dev.mako.vita.code.review.file.ZipView
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private fun OnePage.nodesOnPage() = views().filterIsInstance<RootForTest>().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
private fun OnePage.label(text: String) = nodesOnPage().first { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }

private fun OnePage.scrollToEnd() {
    val scroll = nodesOnPage().firstOrNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
    scroll?.config?.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(0f, 600f)
    frames()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-mdpi")
class ViewersBugsTest {
    @Test
    fun `the open button is reachable above the keyboard after a wrong password`() {
        OnePage().use { page ->
            page.show { PasswordPrompt("This PDF is locked", "That password is not right.", Modifier.height(128.dp)) {} }
            page.scrollToEnd()
            val open = page.label("Open")
            assertTrue(open.boundsInRoot.height > 0 && open.boundsInRoot.height == open.size.height.toFloat())
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-mdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class ZipBugsTest {
    @Test
    fun `both large archive actions fit with large text`() {
        OnePage().use { page ->
            page.show {
                CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                    Box(Modifier.width(320.dp).height(200.dp)) { ZipView("id", { error("unexpected load") }, null, "large.zip", 100_000_000L, null, null) {} }
                }
            }
            page.scrollToEnd()
            for (text in listOf("Load anyway", "Save to phone")) {
                val label = page.label(text)
                val layout = ArrayList<TextLayoutResult>().also { label.config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single()
                assertFalse(text, layout.isLineEllipsized(0))
                assertTrue(text, label.boundsInRoot.width > 0 && label.boundsInRoot.height > 0)
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-mdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class AudioViewersBugsTest {
    @Test
    fun `the audio controls can be reached in a short pane`() {
        OnePage().use { page ->
            page.show { AudioView("/clip.mp3", "recording ".repeat(10), Modifier.height(160.dp)) {} }
            page.scrollToEnd()
            val play = page.nodesOnPage().first { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Play") == true }
            assertTrue(play.boundsInRoot.height >= 72f)

            // Leave fewer than two thumb radii between the page margins during a resize.
            page.show { AudioView("/clip.mp3", "recording", Modifier.requiredWidth(56.dp)) {} }
            val slider = page.nodesOnPage().first { it.config.getOrNull(SemanticsActions.SetProgress) != null }
            assertTrue("slider width = ${slider.size.width}", slider.size.width in 1..13)
            val root = page.views().first()
            root.draw(Canvas(Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)))
        }
    }
}
