package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.Color
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.HttpException
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import dev.mako.vita.code.data.PictureFiles
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageRecoveryTest {
    private fun picture(): MockResponse {
        val body = Buffer()
        Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.CYAN)
            compress(Bitmap.CompressFormat.PNG, 100, body.outputStream())
        }
        return MockResponse.Builder().setHeader("Content-Type", "image/png").body(body).build()
    }

    @Test fun `a renewed link recovers even when a previous app cached an error for that revision`() {
        val app = RuntimeEnvironment.getApplication() as VitaApp
        MockWebServer().use { server ->
            server.start()
            val old = ImageLoader.Builder(app).build()
            val loader = app.newImageLoader(app)
            val key = server.url("/image.png").toString()
            fun fetch(from: ImageLoader, suffix: String) = runBlocking {
                from.execute(ImageRequest.Builder(app).data("$key?$suffix").diskCacheKey(key)
                    .memoryCachePolicy(CachePolicy.DISABLED).size(96).build())
            }
            try {
                server.enqueue(MockResponse(code = 404))
                val first = fetch(old, "old")
                assertTrue(first is ErrorResult)
                assertEquals(404, ((first as ErrorResult).throwable as HttpException).response.code)
                assertEquals(1, server.requestCount)
                server.enqueue(picture())
                val retry = fetch(loader, "new")
                assertTrue("a new signature must reach the server after a cached 404", retry is SuccessResult)
                server.enqueue(MockResponse(code = 500)) // Fail fast if a good entry is ever refetched.
                assertTrue(fetch(loader, "again") is SuccessResult)
                assertEquals("reuse the successful image across signatures", 2, server.requestCount)
            } finally {
                loader.diskCache?.remove(key)
                old.shutdown()
                loader.shutdown()
            }
        }
    }

    @Test fun `the same signed link recovers in chat and the gallery reuses its picture`() = chart(failures = 1) { id, fetches, revision ->
        until("retry after signing") { decoded(revision) }
        tap("Chat gallery")
        until("a thumbnail") { hasCopy(id) }
        assertEquals(2, fetches.get())
    }

    @Test fun `failed automatic renewal stops until the reader retries the picture in place`() = chart(failures = 2) { _, fetches, revision ->
        until("second failure") { fetches.get() >= 2 && sees("Image unavailable") }
        turn(1_000)
        assertEquals(2, fetches.get())
        assertTrue("the failed image offers a retry", stops().any { it.clicks && it.says().contains("Daily chart") })
        tap("Try again")
        until("a new attempt") { decoded(revision) && !sees("Image unavailable") }
        assertEquals(3, fetches.get())
    }

    @Test fun `a renewed Gallery link can be identical to one that just failed`() = chart(failures = 3) { id, fetches, _ ->
        until("chat exhausted its retry") { fetches.get() >= 2 && sees("Image unavailable") }
        tap("Chat gallery")
        until("a thumbnail even after a temporary 404", 6_000) { hasCopy(id) }
        assertEquals(4, fetches.get())
    }

    @Test fun `a temporary delivery error does not mark a signed file as missing from the computer`() = chart(failures = 4) { id, fetches, _ ->
        until("chat exhausted its retry") { fetches.get() >= 2 && sees("Image unavailable") }
        tap("Chat gallery")
        until("the gallery exhausted its retry") { fetches.get() >= 4 }
        turn(500)
        val tile = words().firstOrNull { it.startsWith("chart.png, Daily chart") }
        assertTrue("the failed tile stays available for retry", tile != null)
        tap(tile!!)
        until("a thumbnail after tapping to retry", 6_000) { hasCopy(id) }
        assertEquals(5, fetches.get())
    }

    @Test fun `a signed link that returned invalid bytes cannot poison later decodes`() = chart(
        failures = 1, error = { MockResponse.Builder().setHeader("Content-Type", "image/png").body("bad data").build() },
    ) { _, fetches, revision ->
        until("a fresh download after a decoding failure", 5_000) { decoded(revision) }
        assertEquals(2, fetches.get())
    }

    @Test fun `file previews renew an expired link without leaving a blank screen`() = openImage { id ->
        Route.File(id, "/shop", "chart.png")
    }

    @Test fun `a local image in a Markdown document can also recover`() = openImage { id ->
        Route.File(id, "/shop", "README.md")
    }

    @Test fun `an open image attachment renews its link too`() = openImage { id ->
        Route.Attachment(id, "chart", "chart.png", "image/png", 512)
    }

    private fun openImage(route: (String) -> Route) = StandInMac().use { mac ->
        mac.answers["projects.readFile"] = { json("""{"relativePath":"README.md","contents":"![Chart](chart.png)"}""") }
        val path = "/api/assets/chart.png"
        val revision = System.nanoTime()
        val fetches = AtomicInteger()
        mac.answers["assets.createUrl"] = {
            if ("chart" !in it.toString()) throw Refusal("AssetWorkspaceAssetNotFoundError", "Not found")
            json("""{"relativeUrl":"$path","expiresAt":${System.currentTimeMillis() + 600_000},"fileRevision":"$revision"}""")
        }
        mac.pages[path] = { if (fetches.incrementAndGet() == 1) MockResponse(code = 403) else picture() }
        withTestPhone {
            val host = join(mac)
            workspace.fromMain.open(route(host.id))
            until("first attempt") { fetches.get() > 0 }
            until("the renewed image is decoded", 5_000) { decoded(revision) }
            assertEquals(2, fetches.get())
        }
    }

    private fun Phone.decoded(revision: Long) =
        SingletonImageLoader.get(app).memoryCache?.keys?.any { revision.toString() in it.key } == true

    private fun Phone.hasCopy(id: String) = PictureFiles.copies(app, id).walk().any { it.isFile && it.extension == "webp" }

    private fun chart(
        failures: Int,
        error: () -> MockResponse = { MockResponse(code = 404) },
        check: Phone.(id: String, requests: AtomicInteger, revision: Long) -> Unit,
    ) = StandInMac(id = "chart-${java.util.UUID.randomUUID()}").use { mac ->
        val fetches = AtomicInteger()
        val path = "/api/assets/key/chart.png"
        val revision = System.nanoTime()
        val signed = json("""{"relativeUrl":"$path","expiresAt":${System.currentTimeMillis() + 600_000},"fileRevision":"$revision","imageDimensions":{"width":96,"height":96}}""")
        mac.answers["assets.createUrl"] = {
            if ("chart.png" !in it.toString()) throw Refusal("AssetWorkspaceAssetNotFoundError", "Not found")
            signed
        }
        mac.pages[path] = { if (fetches.incrementAndGet() <= failures) error() else picture() }
        Talk(mac, "t", "The chart").apply {
            turn("Show me the chart", "Here.\n\n![Daily chart](/tmp/chart.png)")
            tell()
        }
        withTestPhone {
            val host = join(mac)
            follow("vitacode://threads/${host.id}/t")
            until("first attempt") { fetches.get() > 0 }
            try {
                check(host.id, fetches, revision)
            } catch (failure: AssertionError) {
                shot("failed-chart-$failures")
                throw AssertionError("After ${fetches.get()} requests and ${mac.asked("assets.createUrl").size} signatures: ${failure.message}", failure)
            }
        }
    }
}
