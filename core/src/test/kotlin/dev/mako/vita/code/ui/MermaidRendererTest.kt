package dev.mako.vita.code.ui

import android.app.Application
import android.net.Uri
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebView
import dev.mako.vita.code.data.Spare
import dev.mako.vita.code.ui.theme.Night
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The page that draws diagrams is large, so it is only there while there is something to draw. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MermaidRendererTest {
    private val page: WebView? get() = MermaidRenderer::class.java.getDeclaredField("page").apply { isAccessible = true }.get(MermaidRenderer) as WebView?
    private fun passes(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    @Test
    fun `the diagram page reads the original script from its local URL only`() {
        val chat = CoroutineScope(Dispatchers.Main).launch { MermaidRenderer.draw(RuntimeEnvironment.getApplication(), "graph TD; A-->B", Night, 2f) }
        try {
            passes(1)
            val view = checkNotNull(page)
            fun fetch(address: String) = view.webViewClient.shouldInterceptRequest(view, object : WebResourceRequest {
                override fun getUrl(): Uri = Uri.parse(address)
                override fun isForMainFrame() = false
                override fun isRedirect() = false
                override fun hasGesture() = false
                override fun getMethod() = "GET"
                override fun getRequestHeaders() = emptyMap<String, String>()
            })!!
            val script = fetch("https://diagram.invalid/mermaid.min.js")
            assertEquals("text/javascript", script.mimeType)
            assertArrayEquals(File("src/main/markdown/mermaid.min.js").readBytes(), script.data.use { it.readBytes() })
            assertEquals(403, fetch("https://elsewhere.invalid/mermaid.min.js").statusCode)
            assertEquals(403, fetch("https://diagram.invalid/mermaid.min.js.lzma").statusCode)
        } finally {
            chat.cancel()
            passes(50)
        }
    }

    @Test
    fun `trimming frees the browser without interrupting an active diagram`() {
        val chat = CoroutineScope(Dispatchers.Main).launch { MermaidRenderer.draw(RuntimeEnvironment.getApplication(), "graph TD; A-->B", Night, 2f) }
        passes(1)
        val drawing = page
        assertNotNull(drawing)
        Spare.drop()
        passes(1)
        assertTrue("the active request is still drawing", page === drawing)
        chat.cancel()
        passes(1)
        assertNull(page)
        assertTrue(shadowOf(drawing).wasDestroyCalled())
    }

    @Test
    fun `the page goes a while after a diagram that nobody waited for`() {
        val chat = CoroutineScope(Dispatchers.Main).launch { MermaidRenderer.draw(RuntimeEnvironment.getApplication(), "graph TD; A-->B", Night, 2f) }
        passes(1)
        val drawing = page
        assertNotNull("it is being drawn", drawing)
        chat.cancel()
        passes(30)
        assertTrue("the next one may come soon", page === drawing)
        passes(20)
        assertNull(page)
        assertTrue(shadowOf(drawing).wasDestroyCalled())
    }
}
