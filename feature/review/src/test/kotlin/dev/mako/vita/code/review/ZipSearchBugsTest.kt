package dev.mako.vita.code.review

import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import dev.mako.vita.code.review.file.ZipView
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi")
class ZipSearchBugsTest {
    @Test
    fun `search shows a folded folder without changing its fold`() = OnePage().use { page ->
        val file = page.app.cacheDir.resolve("tree.zip")
        ZipOutputStream(file.outputStream()).use { it.putNextEntry(ZipEntry("src/file.kt")) }
        page.show { ZipView("z", { "" }, file, file.name, null, null, null) {} }
        page.until { "file.kt" in page.words() }
        page.tap("src")
        page.frames()
        val root = page.views().filterIsInstance<RootForTest>().single()
        fun search(query: String) {
            root.semanticsOwner.getAllSemanticsNodes(false).firstNotNullOf { it.config.getOrNull(SemanticsActions.SetText)?.action }(AnnotatedString(query))
            page.frames()
        }
        search("file")
        assertTrue("file.kt" in page.words())
        val folder = root.semanticsOwner.getAllSemanticsNodes(true).first { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "src" } == true
        }
        assertFalse(SemanticsActions.OnClick in folder.config)
        search("")
        assertFalse("file.kt" in page.words())
    }
}
