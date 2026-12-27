package dev.mako.vita.code.data

import android.net.Uri
import android.os.Looper
import android.webkit.WebResourceRequest
import dev.mako.vita.code.ui.windowProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A preview's way into a computer's localhost belongs to every web view of the app, so the others go before it opens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalRouteTest {
    @Test
    fun `every other page is gone before the way opens, and stays away while it is held`() {
        val gone = ArrayList<String>()
        val first = LocalRoute.watch { gone += "first" }
        val second = LocalRoute.watch { gone += "second" }
        assertFalse(LocalRoute.held.value)
        LocalRoute.hold()
        assertEquals("before hold returns", listOf("first", "second"), gone)
        assertTrue(LocalRoute.held.value)
        // Two previews can overlap for a moment while one takes over from the other.
        LocalRoute.hold()
        LocalRoute.release()
        assertTrue("one still holds it", LocalRoute.held.value)
        LocalRoute.release()
        assertFalse(LocalRoute.held.value)
        first.close()
        gone.clear()
        LocalRoute.hold()
        assertEquals("a page that is closed is not asked again", listOf("second"), gone)
        LocalRoute.release()
        second.close()
    }

    private fun request(address: String, main: Boolean) = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(address)
        override fun isForMainFrame() = main
        override fun isRedirect() = false
        override fun hasGesture() = true
        override fun getMethod() = "POST"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    @Test
    fun `the view for a window a page opens loads nothing and goes`() {
        val named = ArrayList<String>()
        fun probe() = windowProbe(RuntimeEnvironment.getApplication()) { named += it.toString() }

        // The usual way: the address is asked about, and that is all.
        val usual = probe()
        assertTrue(shadowOf(usual).webViewClient.shouldOverrideUrlLoading(usual, request("http://localhost:3000/next", true)))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("http://localhost:3000/next"), named)
        assertTrue(shadowOf(usual).wasDestroyCalled())

        // A form that posts is not asked about. It is answered with nothing, named once, and what its page would fetch is not fetched.
        named.clear()
        val posted = probe()
        val client = shadowOf(posted).webViewClient
        assertEquals(204, client.shouldInterceptRequest(posted, request("https://stranger.example/land", true))!!.statusCode)
        assertEquals(204, client.shouldInterceptRequest(posted, request("http://localhost:8080/admin/delete", false))!!.statusCode)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("https://stranger.example/land"), named)
        assertTrue(shadowOf(posted).wasDestroyCalled())

        // A window without an address never asks for anything, and does not stay for ever.
        val empty = probe()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(11))
        assertTrue(shadowOf(empty).wasDestroyCalled())
        assertEquals(listOf("https://stranger.example/land"), named)
    }
}
