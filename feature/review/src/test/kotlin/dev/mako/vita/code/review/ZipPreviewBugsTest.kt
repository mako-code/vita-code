package dev.mako.vita.code.review

import dev.mako.vita.code.review.file.ZipView
import java.time.Duration
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ZipPreviewBugsTest {
    @Before
    fun frames() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    @Test
    fun `the preview returns to the same folded tree after closing`() = OnePage().use { page ->
        val file = page.app.cacheDir.resolve("preview.zip")
        ZipOutputStream(file.outputStream()).use {
            it.putNextEntry(ZipEntry("src/file.kt"))
            it.putNextEntry(ZipEntry("readme.txt"))
        }
        page.show { ZipView("z", { "" }, file, file.name, null, null, null) {} }
        page.until { "file.kt" in page.words() }
        page.tap("src")
        page.frames()
        page.tap("readme.txt")
        page.frames()
        val back = say(R.string.review_zip_all_files)
        page.tap(back)
        page.frames(2)
        assertTrue(back in page.words())
        page.frames()
        assertFalse(back in page.words())
        assertTrue("src" in page.words())
        assertFalse("file.kt" in page.words())
    }
}
