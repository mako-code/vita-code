package dev.mako.vita.code.review

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.review.file.PublicDocumentDns
import dev.mako.vita.code.review.file.WebDocumentPage
import dev.mako.vita.code.review.file.pdfWidth
import dev.mako.vita.code.ui.Route
import java.net.InetAddress
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h520dp-420dpi", shadows = [LongDocument::class, LongDocument.Sheet::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WebPdfTest {
    @Before fun frames() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    @Test fun `very long pages can zoom within the layout limits and invalid sizes allocate nothing`() {
        assertEquals(2_400, pdfWidth(0.7f, 2_400))
        val shape = 612f / 14_400
        assertTrue(pdfWidth(shape, 7_000) / shape in 65_000f..65_534f)
        for (invalid in listOf(0f, Float.NaN, Float.POSITIVE_INFINITY, 0.00001f, -1f)) {
            assertEquals(0, pdfWidth(invalid, 2_400))
        }
    }

    @Test fun `the document resolver never selects a local address`() {
        for (ip in listOf("127.0.0.1", "10.0.0.4", "100.64.10.1", "192.168.3.2", "172.20.1.1", "169.254.1.2", "::1", "fd00::1", "fe80::1")) {
            assertFalse(ip, PublicDocumentDns.allowed(InetAddress.getByName(ip)))
        }
        assertTrue(PublicDocumentDns.allowed(InetAddress.getByName("1.1.1.1")))
    }

    @Test fun `a failed document can be retried at its requested page and is released on Back`() {
        val link = "https://docs.example/stock%20notes.PDF?version=1"
        // LongDocument stands in for Android's PDF decoder. Exercise the real network, file and UI paths.
        val bytes = "document".toByteArray()
        val requests = CopyOnWriteArrayList<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request.url.toString()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("PDF")
                .code(if (requests.size == 1) 503 else 200).body(bytes.toResponseBody()).build()
        }.build()
        OnePage().use { page ->
            var open by mutableStateOf(true)
            page.show { if (open) WebDocumentPage(Route.WebPdf("$link#page=2"), client) }
            val retry = say(R.string.review_try_again)
            page.until { retry in page.words() }
            assertTrue(page.words().toString(), "stock notes.PDF" in page.words() && "docs.example" in page.words())
            assertFalse(page.words().any { "version=" in it })
            page.tap(retry)
            page.until { "Page 2 of 2" in page.words() }
            assertEquals(listOf(link, link), requests)
            assertTrue(page.words().toString(), "Page 2 of 2" in page.words())
            val directory = page.app.cacheDir.resolve("review-files")
            assertEquals(1, directory.listFiles()!!.size)
            open = false
            page.until { directory.listFiles()!!.isEmpty() }
            assertTrue(directory.listFiles()!!.isEmpty())
        }
    }
}
