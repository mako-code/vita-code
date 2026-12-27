package dev.mako.vita.code.review

import android.app.Application
import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.LocalRoute
import dev.mako.vita.code.review.file.WebDocument
import dev.mako.vita.code.review.pull.SealedHtml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowWebView

/** Counts how often a web view is destroyed. */
@Implements(WebView::class)
class CountingWebView : ShadowWebView() {
    var destroyed = 0
        private set

    @Implementation
    override fun destroy() {
        destroyed++
        super.destroy()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class, shadows = [CountingWebView::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RendererLossTest {
    private object Gone : RenderProcessGoneDetail() {
        override fun didCrash() = true
        override fun rendererPriorityAtExit() = WebView.RENDERER_PRIORITY_BOUND
    }

    private class Asked(private val address: String) : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(address)
        override fun isForMainFrame() = true
        override fun isRedirect() = false
        override fun hasGesture() = true
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    private val address = "https://mac.example/report.html"
    private val failed get() = say(R.string.review_page_failed)
    private val retry get() = say(R.string.review_try_again)

    private fun OnePage.webs() = views().filterIsInstance<WebView>()
    private fun destroyed(view: WebView) = Shadow.extract<CountingWebView>(view).destroyed
    private fun lose(view: WebView) = assertTrue("the app would end with its page", shadowOf(view).webViewClient.onRenderProcessGone(view, Gone))

    /** Loses the page, tries again, and hears from the lost page once more. */
    private fun recovers(content: @Composable () -> Unit) = OnePage().use { page ->
        page.show(content)
        val first = page.webs().single()
        assertFalse(failed in page.words())

        lose(first)
        assertEquals("released before the callback returns", 1, destroyed(first))
        page.frames()
        assertTrue(page.webs().isEmpty())
        assertTrue(failed in page.words())
        assertEquals(1, destroyed(first))

        page.tap(retry)
        page.frames()
        val second = page.webs().single()
        assertNotSame(first, second)
        assertFalse(failed in page.words())

        lose(first)
        page.frames()
        assertEquals(listOf(second), page.webs())
        assertFalse(failed in page.words())
        assertEquals(1, destroyed(first))
        assertEquals(0, destroyed(second))

        // The new page is watched as the first one was.
        lose(second)
        page.frames()
        assertTrue(page.webs().isEmpty())
        assertTrue(retry in page.words())
        assertEquals(1, destroyed(second))
    }

    private fun leavesWithBack(content: @Composable () -> Unit) = OnePage().use { page ->
        var open by mutableStateOf(true)
        lateinit var back: OnBackPressedDispatcher
        page.show {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            BackHandler(open) { open = false }
            if (open) content()
        }
        val view = page.webs().single()
        lose(view)
        page.frames()
        assertTrue(failed in page.words())
        back.onBackPressed()
        page.frames()
        assertFalse(open)
        assertFalse(failed in page.words())
        assertEquals(1, destroyed(view))
    }

    /** A local preview takes the route: the page ends at once, and only once. */
    private fun givesWay(content: @Composable () -> Unit) = OnePage().use { page ->
        page.show(content)
        val first = page.webs().single()
        LocalRoute.hold()
        try {
            assertEquals(1, destroyed(first))
            page.frames()
            assertTrue(page.webs().isEmpty())
            assertEquals(1, destroyed(first))
            lose(first)
            page.frames()
            assertFalse(failed in page.words())
        } finally { LocalRoute.release() }
        page.frames()
        assertNotSame(first, page.webs().single())
        assertEquals(1, destroyed(first))
    }

    @Test fun `a document whose renderer is lost can be tried again`() = recovers { WebDocument(address) {} }
    @Test fun `a sealed page whose renderer is lost can be tried again`() = recovers { SealedHtml("<p>One</p>") }

    @Test fun `Back leaves a document whose renderer is lost`() = leavesWithBack { WebDocument(address) {} }
    @Test fun `Back leaves a sealed page whose renderer is lost`() = leavesWithBack { SealedHtml("<p>One</p>") }

    @Test fun `a document gives way to a local preview and is destroyed once`() = givesWay { WebDocument(address) {} }
    @Test fun `a sealed page gives way to a local preview and is destroyed once`() = givesWay { SealedHtml("<p>One</p>") }

    @Test fun `a lost document neither fails nor steers the one after it`() = OnePage().use { page ->
        var failures = 0
        page.show { WebDocument(address) { failures++ } }
        val first = page.webs().single()
        val answer = WebResourceResponse("text/plain", "utf-8", null)
        lose(first)
        page.frames()
        page.tap(retry)
        page.frames()
        val old = shadowOf(first).webViewClient
        old.onReceivedHttpError(first, Asked(address), answer)
        assertTrue(old.shouldOverrideUrlLoading(first, Asked("https://example.com/a")))
        assertEquals(null, shadowOf(page.app).nextStartedActivity)
        assertEquals(0, failures)

        val second = page.webs().single()
        shadowOf(second).webViewClient.onReceivedHttpError(second, Asked(address), answer)
        assertEquals(1, failures)
    }

    @Test fun `another document or sealed page starts anew after a loss`() {
        OnePage().use { page ->
            var shown by mutableStateOf(address)
            page.show { WebDocument(shown) {} }
            lose(page.webs().single())
            // Also when it changes before the loss was drawn.
            shown = "https://mac.example/other.html"
            page.frames()
            assertFalse(failed in page.words())
            assertEquals(shown, shadowOf(page.webs().single()).lastLoadedUrl)
        }
        OnePage().use { page ->
            var shown by mutableStateOf("<p>One</p>")
            page.show { SealedHtml(shown) }
            lose(page.webs().single())
            shown = "<p>Two</p>"
            page.frames()
            assertFalse(failed in page.words())
            assertEquals(shown, shadowOf(page.webs().single()).lastLoadDataWithBaseURL.data)
        }
    }

    @Test fun `trying again keeps a sealed page sealed`() = OnePage().use { page ->
        page.show { SealedHtml("<p>One</p>") }
        lose(page.webs().single())
        page.frames()
        page.tap(retry)
        page.frames()
        val view = page.webs().single()
        assertFalse(view.settings.allowFileAccess)
        assertFalse(view.settings.allowContentAccess)
        assertFalse(view.settings.domStorageEnabled)
        assertTrue(shadowOf(view).webViewClient.shouldOverrideUrlLoading(view, Asked("https://example.com/a")))
        assertEquals(null, shadowOf(page.app).nextStartedActivity)
        assertEquals(null, shadowOf(view).lastLoadDataWithBaseURL.baseUrl)
    }
}
