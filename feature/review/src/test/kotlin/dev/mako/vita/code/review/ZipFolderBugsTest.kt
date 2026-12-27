package dev.mako.vita.code.review

import android.graphics.Bitmap
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.drawToBitmap
import dev.mako.vita.code.review.file.ZipView
import java.time.Duration
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi")
class ZipFolderBugsTest {
    @Before
    fun frames() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    @Test
    fun `the folder arrow turns through an intermediate angle`() = OnePage().use { page ->
        val file = page.app.cacheDir.resolve("folder.zip")
        ZipOutputStream(file.outputStream()).use { it.putNextEntry(ZipEntry("src/file.kt")) }
        page.show { ZipView("z", { "" }, file, file.name, null, null, null) {} }
        page.until { "file.kt" in page.words() }
        val view = page.views().single { it is RootForTest }
        val label = (view as RootForTest).semanticsOwner.getAllSemanticsNodes(false).first { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "src" } == true
        }.boundsInRoot
        val dp = page.app.resources.displayMetrics.density
        val side = (16 * dp).toInt()
        fun arrow() = Bitmap.createBitmap(view.drawToBitmap(), (label.left - 28 * dp).toInt(), label.center.y.toInt() - side / 2, side, side)
        val open = arrow()
        page.tap("src")
        page.frames(6)
        val turning = arrow()
        page.frames()
        assertFalse(open.sameAs(turning))
        assertFalse(turning.sameAs(arrow()))
    }
}
