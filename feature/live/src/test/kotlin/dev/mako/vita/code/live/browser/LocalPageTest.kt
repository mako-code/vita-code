package dev.mako.vita.code.live.browser

import android.net.Uri
import android.webkit.JsResult
import android.webkit.PageError
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import dev.mako.vita.code.data.media
import dev.mako.vita.code.live.LiveStage
import dev.mako.vita.code.testing.StandInMac
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowWebView

/** The web view of the tests has no profiles. */
@Implements(WebViewCompat::class)
class OneProfile {
    companion object {
        @JvmStatic @Implementation fun setProfile(view: WebView, name: String) = Unit
    }
}

/** Nor do they have the app's native library, which only a connection to the page's way asks for. */
@Implements(Loopback::class)
internal class NoLibrary {
    companion object {
        @JvmStatic @Implementation fun __staticInitializer__() = Unit
    }
}

/** Counts how often a view is destroyed. Android's own does not take it well a second time. */
@Implements(WebView::class)
class CountedWebView : ShadowWebView() {
    var destroys = 0

    @Implementation public override fun destroy() {
        destroys++
        super.destroy()
    }
}

/** What a page's dialog was answered. */
@Implements(JsResult::class)
class DialogAnswer {
    val given = ArrayList<String>()

    @Implementation fun confirm() { given += "confirm" }
    @Implementation fun cancel() { given += "cancel" }
}

internal object Crash : RenderProcessGoneDetail() {
    override fun didCrash() = true
    override fun rendererPriorityAtExit() = WebView.RENDERER_PRIORITY_IMPORTANT
}

/** A page of a computer's localhost and what is said when it can't be reached. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [OneProfile::class, NoLibrary::class, CountedWebView::class, DialogAnswer::class], instrumentedPackages = ["androidx.webkit", "dev.mako.vita.code.live.browser.Loopback"])
class LocalPageTest {
    private val mac = StandInMac()
    private val stage = LiveStage(mac)
    private val page = LocalPage(stage.activity, "p", TunnelRoute(stage.host, stage.graph.media), { _, _, _ -> }, {}, {})
    private val client = shadowOf(page.view).webViewClient

    @After fun end() {
        page.close()
        stage.end()
        mac.close()
    }

    private fun arrives(address: String) {
        shadowOf(page.view).pushEntryToHistory(address)
        client.onPageStarted(page.view, address, null)
    }

    private fun fails(address: String) = client.onReceivedError(page.view, object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(address)
        override fun isForMainFrame() = true
        override fun isRedirect() = false
        override fun hasGesture() = true
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }, PageError("refused"))

    @Test
    fun `going back from a page that failed shows the one before it`() {
        arrives("http://localhost:3000/")
        arrives("http://localhost:4000/")
        fails("http://localhost:4000/")
        assertNotNull(page.failure)
        page.back()
        client.onPageStarted(page.view, "http://localhost:3000/", null)
        assertNull("the error is gone", page.failure)
        assertEquals("http://localhost:3000/", page.url)
        assertEquals(1, shadowOf(page.view).goBackInvocations)
        fails("http://localhost:3000/")
        assertEquals("one that fails as well says so", "http://localhost:3000/", page.failure?.url)
    }

    private val destroys get() = Shadow.extract<CountedWebView>(page.view).destroys

    private fun asks(): DialogAnswer {
        val result = Shadow.newInstanceOf(JsResult::class.java)
        shadowOf(page.view).webChromeClient!!.onJsConfirm(page.view, "http://localhost:3000/", "Sure?", result)
        return Shadow.extract(result)
    }

    @Test
    fun `a page that crashed is destroyed once and has nothing to go back to`() {
        arrives("http://localhost:3000/")
        arrives("http://localhost:4000/")
        assertTrue(page.canGoBack)
        val waiting = asks()
        val answer = page.ask!!.answer
        assertTrue(client.onRenderProcessGone(page.view, Crash))
        assertTrue(page.crashed)
        assertFalse(page.canGoBack)
        assertNull("nobody can answer the page any more", page.ask)
        answer(true, "", "")
        assertEquals("the dialog is answered once", listOf("cancel"), waiting.given)
        assertTrue(client.onRenderProcessGone(page.view, Crash))
        page.close()
        page.close()
        assertEquals(1, destroys)
    }

    @Test
    fun `a page that was closed is destroyed once, also if word of a crash comes later`() {
        page.close()
        page.close()
        assertTrue(client.onRenderProcessGone(page.view, Crash))
        assertFalse(page.crashed)
        assertEquals(1, destroys)
    }

    @Test
    fun `what arrives after a crash changes nothing and does not reach the view`() {
        page.load("http://localhost:3000/")
        arrives("http://localhost:3000/")
        arrives("http://localhost:4000/")
        client.onRenderProcessGone(page.view, Crash)
        val shadow = shadowOf(page.view)
        val paused = shadow.wasOnPauseCalled()
        assertTrue("the view itself still says so", page.view.canGoBack())
        client.onPageFinished(page.view, "http://localhost:5000/")
        client.doUpdateVisitedHistory(page.view, "http://localhost:5000/", false)
        fails("http://localhost:5000/")
        assertFalse(page.canGoBack)
        assertNull(page.failure)
        assertEquals("http://localhost:4000/", page.url)
        assertEquals("a late dialog is turned down", listOf("cancel"), asks().given)
        assertNull(page.ask)
        page.back()
        page.reload()
        page.pause()
        assertEquals(0, shadow.goBackInvocations)
        assertEquals(0, shadow.reloadInvocations)
        assertEquals(paused, shadow.wasOnPauseCalled())
        page.load("http://localhost:6000/")
        assertEquals("the address waits for the next page", "http://localhost:6000/", page.url)
        assertEquals("http://localhost:3000/", shadow.lastLoadedUrl)
        page.close()
        page.load("http://localhost:7000/")
        assertEquals("http://localhost:6000/", page.url)
    }
}
