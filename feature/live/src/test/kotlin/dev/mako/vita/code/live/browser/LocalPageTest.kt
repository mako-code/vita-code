package dev.mako.vita.code.live.browser

import android.net.Uri
import android.webkit.PageError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import dev.mako.vita.code.data.media
import dev.mako.vita.code.live.LiveStage
import dev.mako.vita.code.testing.StandInMac
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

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

/** A page of a computer's localhost and what is said when it can't be reached. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [OneProfile::class, NoLibrary::class], instrumentedPackages = ["androidx.webkit", "dev.mako.vita.code.live.browser.Loopback"])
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
}
