package dev.mako.vita.code.live.browser

import android.content.pm.PackageInfo
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import dev.mako.vita.code.live.LiveStage
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowWebView

/** A web view that has what a local preview needs. */
@Implements(WebViewFeature::class)
class PreviewFeatures {
    companion object {
        @JvmStatic @Implementation fun isFeatureSupported(name: String): Boolean = name == WebViewFeature.PROXY_OVERRIDE || name == WebViewFeature.MULTI_PROFILE
    }
}

/** The one route of all web views, and when it was opened and closed. */
@Implements(ProxyController::class)
class RouteLog {
    companion object {
        val steps = CopyOnWriteArrayList<String>()
        private val controller by lazy {
            object : ProxyController() {
                override fun setProxyOverride(config: ProxyConfig, executor: Executor, listener: Runnable) {
                    steps += "open"
                    executor.execute(listener)
                }

                override fun clearProxyOverride(executor: Executor, listener: Runnable) {
                    steps += "close"
                    executor.execute(listener)
                }
            }
        }

        @JvmStatic @Implementation fun getInstance(): ProxyController = controller
    }
}

/** What is left to do on the phone when a page of a computer's localhost has crashed. */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [35], qualifiers = "w411dp-h891dp-420dpi", shadows = [OneProfile::class, NoLibrary::class, PreviewFeatures::class, RouteLog::class],
    instrumentedPackages = ["androidx.webkit", "dev.mako.vita.code.live.browser.Loopback"],
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LocalPreviewCrashTest {
    private val mac = StandInMac()
    private lateinit var stage: LiveStage

    @Before fun begin() {
        RouteLog.steps.clear()
        ShadowWebView.setCurrentWebViewPackage(PackageInfo().apply { packageName = "com.google.android.webview" })
        stage = LiveStage(mac)
        stage.show { LocalPreviewScreen(Route.LocalPreview(mac.id, "http://localhost:3000/")) }
        stage.until("the page") { web() != null }
    }

    @After fun end() {
        if (::stage.isInitialized) stage.end()
        mac.close()
    }

    private fun web() = stage.find(stage.root) { it is WebView } as WebView?

    /** The page goes on to a second address, so that there is one to go back to. */
    private fun goesOn(): WebView {
        val view = web()!!
        shadowOf(view).setCanGoBack(true)
        shadowOf(view).webViewClient.onPageFinished(view, "http://localhost:3000/next")
        stage.pass(300)
        return view
    }

    private fun crashes(view: WebView) {
        assertTrue(shadowOf(view).webViewClient.onRenderProcessGone(view, Crash))
        stage.until("word of the crash") { stage.sees("The page stopped working") }
    }

    private fun back() = stage.activity.onBackPressedDispatcher.onBackPressed()

    @Test
    fun `Back leaves a page that crashed instead of asking the dead view`() {
        val view = goesOn()
        back()
        assertEquals("a living page goes back itself", 1, shadowOf(view).goBackInvocations)
        assertFalse(stage.activity.isFinishing)
        crashes(view)
        assertTrue(shadowOf(view).wasDestroyCalled())
        assertEquals("the dead view is off the screen", null, web())
        back()
        assertTrue(stage.activity.isFinishing)
        assertEquals(1, shadowOf(view).goBackInvocations)
    }

    @Test
    fun `trying again opens a new view where the page was, over a route that stays open`() {
        val dead = goesOn()
        crashes(dead)
        stage.tap("Try again")
        stage.until("another page") { web() != null }
        val next = web()!!
        assertNotSame(dead, next)
        assertEquals("http://localhost:3000/next", shadowOf(next).lastLoadedUrl)
        // Were the old route closed after the new one opened, localhost would be this phone's.
        assertEquals(listOf("open", "close", "open"), RouteLog.steps.toList())
        assertFalse(stage.sees("The page stopped working"))
        stage.show(null)
        stage.until("the route closes") { RouteLog.steps.size == 4 }
        assertEquals("close", RouteLog.steps.last())
    }

    @Test
    fun `reloading a page that crashed opens a new view as well`() {
        val dead = goesOn()
        crashes(dead)
        stage.tap("Reload")
        stage.until("another page") { web() != null }
        assertNotSame(dead, web())
        assertEquals(0, shadowOf(dead).reloadInvocations)
        assertEquals(listOf("open", "close", "open"), RouteLog.steps.toList())
    }

    @Test
    fun `an address that was on its way when the page crashed is not loaded by the dead view`() {
        val view = goesOn()
        val before = shadowOf(view).lastLoadedUrl
        // The page view is asked to load this one a moment later, under the computer's own name.
        assertTrue(shadowOf(view).webViewClient.shouldOverrideUrlLoading(view, object : WebResourceRequest {
            override fun getUrl(): Uri = Uri.parse("http://0.0.0.0:4000/")
            override fun isForMainFrame() = true
            override fun isRedirect() = false
            override fun hasGesture() = true
            override fun getMethod() = "GET"
            override fun getRequestHeaders() = emptyMap<String, String>()
        }))
        crashes(view)
        stage.pass(300)
        assertEquals(before, shadowOf(view).lastLoadedUrl)
        stage.tap("Try again")
        stage.until("another page") { web() != null }
        assertEquals("http://localhost:3000/next", shadowOf(web()!!).lastLoadedUrl)
    }
}
