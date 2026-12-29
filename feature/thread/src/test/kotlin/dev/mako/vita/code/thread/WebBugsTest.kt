package dev.mako.vita.code.thread

import android.app.Application
import android.net.Uri
import android.view.View
import android.webkit.PageError
import android.webkit.WebResourceRequest
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.LocalRoute
import dev.mako.vita.protocol.HTML_RENDER_MIN_HEIGHT
import dev.mako.vita.protocol.HtmlRenderReference
import dev.mako.vita.protocol.htmlRenderFileName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WebBugsTest {
    @Config(qualifiers = "w411dp-h891dp-420dpi")
    @Test fun `long titles leave room for the visible full screen action`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val title = "Private files · Full workspace on the encrypted drive"
            val at = System.currentTimeMillis()
            var opened = false
            stage.over = { PreviewHeader(title, false, true, { error("Tapped title") }, { opened = true }, at = at) }
            stage.turn(500)
            stage.shot("preview-toolbar")
            assertEquals(true, stage.places(title).single().right < stage.places("Full screen").single().left)
            val stamp = stage.places(timeLabel(at, clockOnly = true)).single()
            assertFalse(stamp.overlaps(stage.places(title).single()))
            assertTrue(stamp.right < stage.places("Full screen").single().left)
            stage.tap("Full screen")
            assertEquals(true, opened)
        } finally { stage.end() }
    }

    @Test fun `a report can fold in place or open separately at large text`() {
        val stage = ThreadStage(font = 2f)
        try {
            stage.show(Script.shell(), Script.working().state())
            val title = "Full workspace on the encrypted drive"
            val folded = androidx.compose.runtime.mutableStateOf(false)
            var opens = 0
            stage.over = {
                Column(Modifier.width(288.dp)) {
                    PreviewHeader(title, folded.value, true, { folded.value = !folded.value }, { opens++ }, at = 1_000L)
                }
            }
            stage.turn(500)
            stage.shot("preview-toolbar-large")
            stage.tap(title)
            assertEquals(true, folded.value)
            assertEquals(0, opens)
            stage.tap("Full screen")
            assertEquals(1, opens)
            assertEquals(true, folded.value)
        } finally { stage.end() }
    }

    private fun ThreadStage.loadPage(page: HtmlSession, line: PlayedLine): PageView {
        assertTrue("requested the page", waitFor { line.asked("assets.createUrl").isNotEmpty() })
        line.answer(line.asked("assets.createUrl").single(), json("""{"relativeUrl":"/sample.html","expiresAt":${System.currentTimeMillis() + 3_600_000}}"""))
        assertTrue("attached the page", waitFor { page.view?.parent != null })
        val web = checkNotNull(page.view)
        val url = web.url.orEmpty()
        web.webViewClient.onPageCommitVisible(web, "https://other.invalid/")
        assertEquals(HtmlSession.Stage.Loading, page.stage)
        web.webViewClient.onPageCommitVisible(web, url)
        assertEquals("a slow resource must not hide a usable page", HtmlSession.Stage.Shown, page.stage)
        web.webViewClient.onPageFinished(web, url)
        assertEquals(HtmlSession.Stage.Shown, page.stage)
        return web
    }

    @Test fun `a page whose address was lost retries once on the next socket even if the link label never changed`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val line = PlayedLine(stage.host.connection)
            val reference = HtmlRenderReference("att-1", "Drawing", 180)
            val page = stage.host.mediaParts.shelf.of("page:att-1") { HtmlSession(stage.host, reference) }
            stage.over = { HtmlRender(stage.host, reference, Modifier) }
            assertTrue(stage.waitFor { line.asked("assets.createUrl").size == 1 })
            line.disconnect()
            assertTrue(stage.waitFor { page.stage == HtmlSession.Stage.Failed })
            stage.turn(500)
            assertTrue(stage.sees("Page unavailable. Tap to load it again."))
            assertEquals(1, line.asked("assets.createUrl").size)
            val next = PlayedLine(stage.host.connection)
            stage.loadPage(page, next)
            assertEquals(1, next.asked("assets.createUrl").size)
        } finally { stage.end() }
    }

    private fun PageView.cutOff() {
        val address = Uri.parse(url.orEmpty())
        webViewClient.onReceivedError(this, object : WebResourceRequest {
            override fun getUrl(): Uri = address
            override fun isForMainFrame() = true
            override fun isRedirect() = false
            override fun hasGesture() = false
            override fun getMethod() = "GET"
            override fun getRequestHeaders() = emptyMap<String, String>()
        }, PageError("Connection reset"))
    }

    @Test fun `a page cut off twice waits for the next socket and then loads by itself`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val reference = HtmlRenderReference("att-1", "Drawing", 180)
            val resource = attachmentRef(stage.host.environmentId, "att-1", htmlRenderFileName("Drawing"), "text/html").resource
            val signed = json("""{"relativeUrl":"/sample.html","expiresAt":${System.currentTimeMillis() + 3_600_000}}""")
            PlayedLine(stage.host.connection).assets[resource] = signed
            val page = stage.host.mediaParts.shelf.of("page:att-1") { HtmlSession(stage.host, reference) }
            stage.over = { HtmlRender(stage.host, reference, Modifier) }
            assertTrue(stage.waitFor { page.view?.parent != null })
            val first = checkNotNull(page.view)
            first.cutOff()
            assertTrue("signed again once", stage.waitFor { page.view?.parent != null && page.view !== first })
            checkNotNull(page.view).cutOff()
            stage.turn(500)
            assertEquals(HtmlSession.Stage.Failed, page.stage)
            assertNull("no endless reload on the same socket", page.view)
            assertTrue(stage.sees("Page unavailable. Tap to load it again."))

            PlayedLine(stage.host.connection).assets[resource] = signed
            assertTrue("loads again without a tap", stage.waitFor { page.view?.parent != null })
            val web = checkNotNull(page.view)
            web.webViewClient.onPageCommitVisible(web, web.url.orEmpty())
            assertEquals(HtmlSession.Stage.Shown, page.stage)
        } finally { stage.end() }
    }

    @Test fun `a page and its picture share the chat window and Back closes one at a time`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val parts = stage.host.mediaParts
            val line = PlayedLine(stage.host.connection)
            val reference = HtmlRenderReference("att-1", "Drawing", 180)
            val page = parts.shelf.of("page:att-1") { HtmlSession(stage.host, reference) }
            stage.over = { HtmlRender(stage.host, reference, Modifier) }
            val web = stage.loadPage(page, line)
            assertTrue(stage.sees("Full screen"))
            // Robolectric's WebView provider stubs requestFocus. Focus its actual AndroidView
            // container so the same focused subtree leaves Compose on both transitions.
            fun focusPage() {
                val frame = web.parent as View
                frame.isFocusableInTouchMode = true
                assertTrue(frame.requestFocus())
            }
            val inline = web.parent
            assertTrue(web.resumed)
            focusPage()
            stage.tap("Full screen")
            assertSame(page, parts.page)
            assertSame(stage.root, web.rootView)
            assertTrue(web.parent != null && web.parent !== inline)
            assertTrue(web.resumed)
            assertTrue(stage.places("Back to chat").single().height > 0f)
            val picture = GalleryImage("missing.png", asset = AssetRef.media(stage.host.environmentId, "t", "/missing.png"))
            stage.host.openGallery(listOf(picture), 0, null)
            stage.turn(500)
            assertFalse(ShadowDialog.getShownDialogs().any { it.isShowing })
            assertTrue(stage.places("Close").single().height > 0f)
            assertTrue(stage.sees("Loading…"))
            assertTrue("requested the picture", stage.waitFor { line.asked("assets.createUrl").size == 2 })
            line.refuse(line.asked("assets.createUrl").last(), "Missing")
            assertTrue(stage.sees("This picture can’t be shown."))
            assertTrue(stage.sees("Try again"))
            assertEquals(2, parts.covers.size)
            stage.goBack()
            assertNull(parts.gallery)
            assertSame(page, parts.page)
            assertSame(web, page.view)
            assertEquals(1, parts.covers.size)
            stage.goBack()
            assertNull(parts.page)
            assertTrue(parts.covers.isEmpty())
            assertSame(web, page.view)
            assertSame(stage.root, web.rootView)
            assertTrue(stage.sees("Full screen"))
            assertTrue("the old full-screen layer must not pause the inline page", web.resumed)
            focusPage()
            stage.tap("Full screen")
            assertTrue(web.resumed)
            assertTrue(stage.sees("Back to chat"))
            stage.tap("Back to chat")
            assertNull(parts.page)
            assertSame(web, page.view)
            assertTrue(web.resumed)
            assertEquals(1, page.places)
            stage.over = null
            stage.turn(200)
            assertFalse("a page out of sight must pause", web.resumed)
        } finally { stage.end() }
    }

    @Test fun `a full screen page recovers without an inline row to restart its renderer`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val parts = stage.host.mediaParts
            val line = PlayedLine(stage.host.connection)
            val page = parts.shelf.of("page:att-1") { HtmlSession(stage.host, HtmlRenderReference("att-1", "Drawing", 180)) }
            parts.page = page
            val first = stage.loadPage(page, line)
            // A local preview stops all other scripts until it releases the route.
            LocalRoute.hold()
            try {
                stage.turn(300)
                assertNull(page.view)
                assertTrue(stage.sees("Back to chat"))
            } finally { LocalRoute.release() }
            assertTrue("reattached after the local preview closed", stage.waitFor { page.view?.parent != null })
            val web = checkNotNull(page.view)
            assertTrue(first !== web)

            // A navigation the page may not make destroys its WebView. Keep a way out and a retry.
            web.webViewClient.onPageStarted(web, "https://other.invalid/", null)
            assertTrue(stage.sees("Page unavailable. Tap to load it again."))
            stage.tap("Page unavailable. Tap to load it again.")
            assertTrue(stage.waitFor { page.view?.parent != null && page.view !== web })
            stage.tap("Back to chat")
            assertNull(parts.page)
            assertTrue(parts.covers.isEmpty())
        } finally { stage.end() }
    }

    @Test fun `only bounded page measurements can resize an inline report`() {
        fun height(value: Long) = readOverflow(parseJson("""{"type":"vita-page-overflow","x":false,"y":true,"height":$value}"""))?.height
        assertEquals(280, height(280))
        assertEquals(null, height(-1))
        assertEquals(null, height(Long.MAX_VALUE))
    }

    @Test fun `a short page leaves room for all the words about trying again`() {
        val stage = ThreadStage(font = 2f)
        try {
            stage.show(Script.shell(), Script.working().state())
            val line = PlayedLine(stage.host.connection)
            val page = HtmlRenderReference("att-1", "Drawing", HTML_RENDER_MIN_HEIGHT)
            val words = "Page unavailable. Tap to load it again."
            stage.over = {
                Column(Modifier.width(240.dp).verticalScroll(rememberScrollState())) {
                    HtmlRender(stage.host, page, Modifier)
                    PageNote(words)
                }
            }
            stage.turn(500)
            line.refuse(line.asked("assets.createUrl").single(), "Missing")
            stage.turn(500)
            val notes = stage.places(words).sortedBy { it.top }
            assertEquals(2, notes.size)
            assertEquals(notes.last().height, notes.first().height, 1f)
        } finally {
            stage.end()
        }
    }
}
