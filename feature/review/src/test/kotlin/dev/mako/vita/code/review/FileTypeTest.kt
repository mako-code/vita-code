package dev.mako.vita.code.review

import android.app.Application
import dev.mako.vita.code.review.file.mimeOf
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FileTypeTest {
    @Test
    fun `TypeScript is code and films stay films`() {
        // As every other code that Android has no type for. As plain text it would be saved as App.ts.txt.
        for (name in listOf("App.kt", "App.ts", "index.d.ts", "vite.config.mts")) assertEquals(name, "application/octet-stream", mimeOf(name))
        assertEquals("application/octet-stream", mimeOf("App.ts", "video/mp2t"))
        for (name in listOf("a.mp4", "a.mov", "a.webm", "a.mpg", "a.wmv", "a.flv")) assertEquals(name, "video", mimeOf(name).substringBefore('/'))
        assertEquals("video/mp4", mimeOf("no-ending", "video/mp4"))
        assertEquals("image/png", mimeOf("a.png"))
        assertEquals("text/plain", mimeOf("a.txt"))
    }
}
