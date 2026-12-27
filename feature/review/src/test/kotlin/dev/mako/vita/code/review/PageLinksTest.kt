package dev.mako.vita.code.review

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import dev.mako.vita.code.review.file.WebDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageLinksTest {
    private class Touched(private val address: String) : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(address)
        override fun isForMainFrame() = true
        override fun isRedirect() = false
        override fun hasGesture() = true
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    @Test
    fun `a page opens the web outside and no other app`() = OnePage().use { page ->
        page.show { WebDocument("https://mac.example/report.html") {} }
        val view = page.views().filterIsInstance<WebView>().single()
        fun touch(address: String) = assertTrue(address, shadowOf(view).webViewClient.shouldOverrideUrlLoading(view, Touched(address)))
        val phone = shadowOf(page.app)
        // Without an app for them, as on most phones.
        phone.checkActivities(true)
        for (address in listOf("vscode://file/src/App.kt:12", "file:///Users/sam/coverage/index.html", "tel:123", "https://example.com/a")) touch(address)
        assertNull(phone.nextStartedActivity)
        // And with one for each.
        phone.checkActivities(false)
        for (address in listOf("tel:123", "market://details?id=a", "vitacode://chat", "https://example.com/a.APK.pdf", "https://example.com/a%2exApK")) touch(address)
        assertNull("what is written in a page starts no app", phone.nextStartedActivity)
        touch("https://example.com/a")
        val opened = phone.nextStartedActivity
        assertEquals(Intent.ACTION_VIEW to "https://example.com/a", opened.action to opened.dataString)
    }
}
