package dev.mako.vita.code.live.browser

import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.webkit.ConsoleMessage
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.compose.ui.geometry.Offset
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.live.LiveStage
import dev.mako.vita.code.live.Sight
import dev.mako.vita.code.live.marked
import dev.mako.vita.code.live.takeIn
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.ContextMaxRecords
import dev.mako.vita.protocol.PageError
import dev.mako.vita.protocol.PageRect
import dev.mako.vita.protocol.PickedElement
import dev.mako.vita.protocol.str
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowWebView

/** A page of the computer goes into the chat it was opened from, with what is wrong on it, and nothing is sent. */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [35], qualifiers = "w411dp-h891dp-420dpi", shadows = [OneProfile::class, NoLibrary::class, PreviewFeatures::class, RouteLog::class],
    instrumentedPackages = ["androidx.webkit", "dev.mako.vita.code.live.browser.Loopback"],
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShowAgentTest {
    private val mac = StandInMac()
    private lateinit var stage: LiveStage

    @Before fun begin() {
        ShadowWebView.setCurrentWebViewPackage(PackageInfo().apply { packageName = "com.google.android.webview" })
        stage = LiveStage(mac)
    }

    @After fun end() {
        stage.end()
        mac.close()
    }

    private fun open(threadId: String?) {
        stage.show { LocalPreviewScreen(Route.LocalPreview(mac.id, "http://localhost:3000/", threadId)) }
        stage.until("the page") { web() != null }
    }

    private fun web() = stage.find(stage.root) { it is WebView } as WebView?
    private fun says(message: String, level: ConsoleMessage.MessageLevel = ConsoleMessage.MessageLevel.ERROR) {
        shadowOf(web()!!).webChromeClient.onConsoleMessage(ConsoleMessage(message, "http://localhost:3000/app.js", 7, level))
        stage.pass(400)
    }

    @Test fun `a local page stays alive across floating and comparing`() {
        var chat: String? = null
        stage.show {
            LocalPreviewScreen(Route.LocalPreview(mac.id, "http://localhost:3000/", "t")) { chat = it.threadId }
        }
        stage.until("the page") { web() != null }
        val original = requireNotNull(web())
        fun action(label: String) {
            stage.pass(500)
            stage.tap("Show the agent")
            stage.until(label) { stage.sees(label) }
            original.run { right = 1080; bottom = 1800 }
            stage.tap(label)
        }
        action("Save before view")
        action("Float over chat")
        stage.until("same chat") { chat == "t" && stage.sees("Full screen") }
        assertTrue(web() === original)
        stage.tap("Full screen")
        action("Compare with before")
        stage.until("the slider") { stage.sees("Close") }
        stage.tap("Close")
        action("Clear before view")
        assertTrue(web() === original)
    }

    @Test fun `errors of a page are counted, and a reload begins anew`() {
        open("t")
        says("only a hint", ConsoleMessage.MessageLevel.WARNING)
        assertFalse(stage.sees("page error"))
        says("from the page itself")
        says("Uncaught TypeError: save is not a function")
        assertTrue("${stage.words()}", stage.sees("2 page errors"))
        says("Uncaught TypeError: save is not a function")
        assertTrue("the same one again is no third", stage.sees("2 page errors"))
        stage.tap("Hide page errors")
        stage.until("they are put away") { !stage.sees("page errors") }
        says("another")
        assertTrue(stage.sees("3 page errors"))
        shadowOf(web()!!).webViewClient.onPageStarted(web()!!, "http://localhost:3000/", null)
        stage.until("nothing is left of the page before") { !stage.sees("page errors") }
    }

    @Test fun `a quick page speaks before its view says that it has begun`() {
        open("t")
        says("from the page before")
        says("and once more")
        stage.tap("Hide page errors")
        val view = web()!!
        val client = shadowOf(view).webViewClient
        client.shouldInterceptRequest(view, object : WebResourceRequest {
            override fun getUrl(): Uri = Uri.parse("http://localhost:3000/")
            override fun isForMainFrame() = true
            override fun isRedirect() = false
            override fun hasGesture() = false
            override fun getMethod() = "GET"
            override fun getRequestHeaders() = emptyMap<String, String>()
        })
        stage.pass(50)
        says("price is NaN")
        client.onPageStarted(view, "http://localhost:3000/", null)
        stage.until("only what the new page has said") { stage.sees("1 page error") }
    }

    @Test fun `the picture lands in the draft of its chat and is not sent`() {
        open("t")
        says("Uncaught TypeError: save is not a function")
        // A web view gets no size of its own here.
        web()!!.run { right = 1080; bottom = 1800 }
        stage.shot("preview-errors")
        stage.tap("Show the agent")
        stage.tap("Picture of this page")
        stage.until("the picture to draw on") { stage.sees("What should change?") }
        stage.tap("Include page errors")
        stage.shot("preview-show-agent")
        stage.tap("Attach to message")
        val draft = stage.graph.drafts.open(Drafts.thread(mac.id, "t"))
        stage.until("the picture is in the message") { draft.files.isNotEmpty() && draft.liveRecords().size == 3 }
        assertEquals(listOf("image", "preview-annotation", "terminal"), draft.liveRecords().map { it["kind"].str() }.sortedBy { listOf("image", "preview-annotation", "terminal").indexOf(it) })
        assertTrue(draft.liveRecords().single { it["kind"].str() == "terminal" }["text"].str()!!.contains("save is not a function"))
        assertEquals("the chat it came from is there again", 1, stage.backs)
        assertTrue("no other chat has it", stage.graph.drafts.open(Drafts.thread(mac.id, "other")).blank)
        assertTrue("nothing went out", mac.calls.none { it.method.startsWith("message") || it.method.startsWith("run") || it.method.startsWith("thread.") })
    }

    private val picture = Bitmap.createBitmap(100, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }

    @Test fun `a message without room takes all of it or nothing`() = runBlocking {
        val key = Drafts.thread(mac.id, "full")
        val draft = stage.graph.drafts.open(key)
        repeat(ContextMaxRecords - 2) { n -> assertTrue(draft.mention(buildJsonObject { put("version", 1); put("kind", "terminal"); put("contextId", "c$n"); put("label", "c$n") })) }
        val before = draft.string
        assertFalse(stage.graph.takeIn(key, Sight(picture, "page", "http://localhost:3000/", errors = listOf(PageError("boom"))), "Fix it", emptyList(), errors = true))
        assertEquals(before, draft.string)
        assertTrue(draft.files.isEmpty())
        assertTrue(stage.graph.takeIn(key, Sight(picture, "page", "http://localhost:3000/"), "Fix it", emptyList(), errors = false))
        assertEquals(ContextMaxRecords, draft.liveRecords().size)
        assertTrue(draft.string.trimEnd().endsWith("Fix it"))
    }

    @Test fun `marks are drawn where they were made`() {
        val element = PickedElement("a", null, "", "", "", null, null, null, null, null, PageRect(0.5f, 0.5f, 0.9f, 0.9f))
        val next = marked(picture, element, listOf(listOf(Offset(0.1f, 0.1f), Offset(0.4f, 0.1f))))
        assertFalse("the line", next.getPixel(25, 20) == Color.WHITE)
        assertFalse("the frame", next.getPixel(50, 140) == Color.WHITE)
        assertEquals("the rest", Color.WHITE, next.getPixel(25, 180))
        assertEquals("the page stays as it was", Color.WHITE, picture.getPixel(25, 20))
    }
}
