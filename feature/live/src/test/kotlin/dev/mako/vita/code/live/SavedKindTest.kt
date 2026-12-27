package dev.mako.vita.code.live

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SavedKindTest {
    @Test
    fun `TypeScript from the browser is a file and a film stays a film`() {
        for (name in listOf("App.ts", "vite.config.mts")) {
            assertEquals(name, "application/octet-stream", mimeTypeOf(name))
            assertEquals(name, "application/octet-stream", mimeTypeOf(name, "video/mp2t"))
        }
        assertEquals("text/javascript", mimeTypeOf("App.ts", "text/javascript; charset=utf-8"))
        assertEquals("video/mp4", mimeTypeOf("a.mp4"))
        assertEquals("video/webm", mimeTypeOf("a", "video/webm"))
    }
}
