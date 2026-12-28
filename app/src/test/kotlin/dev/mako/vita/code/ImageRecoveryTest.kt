package dev.mako.vita.code

import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkInfo
import android.graphics.Canvas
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNetworkInfo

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

    @Test fun `a picture shown inline has a Gallery copy before the original goes away`() = chart(failures = 0) { id, fetches, revision ->
        until("the picture in chat") { decoded(revision) }
        until("Gallery saved the inline picture without opening Gallery") { hasCopy(id) }
        assertEquals("using the bytes already on this phone", 1, fetches.get())
    }

    @Test fun `a running tool's temporary screenshots survive cleanup before Gallery opens`() = screenshots(live = true)

    @Test fun `one retry brings back an entire missing batch as soon as the files return`() = screenshots(live = false)

    @Suppress("DEPRECATION")
    private fun screenshots(live: Boolean) = StandInMac(id = "temporary-${java.util.UUID.randomUUID()}").use { mac ->
        val removed = AtomicBoolean(!live)
        val fetches = AtomicInteger()
        val files = mapOf("before" to Color.rgb(115, 70, 180), "after" to Color.rgb(20, 128, 99))
        mac.answers["assets.createUrl"] = { request ->
            val file = files.keys.firstOrNull { "/tmp/$it.png" in request.toString() }
            if (removed.get() || file == null) throw Refusal("AssetWorkspaceAssetNotFoundError", "Not found")
            json("""{"relativeUrl":"/api/assets/key/$file.png","expiresAt":${System.currentTimeMillis() + 600_000},"fileRevision":"$file","imageDimensions":{"width":320,"height":640}}""")
        }
        files.forEach { (file, color) ->
            val image = sampleOrdersPage(320, 640, color)
            mac.pages["/api/assets/key/$file.png"] = {
                fetches.incrementAndGet()
                if (removed.get()) MockResponse(code = 404)
                else MockResponse.Builder().setHeader("Content-Type", "image/png").body(Buffer().write(image)).build()
            }
        }
        Talk(mac, "t", "Screenshots", ago = 10_000).apply {
            starts()
            said("Compare two screens")
            files.keys.forEach { file ->
                add("dynamic_tool", more = mapOf(
                    "toolName" to JsonPrimitive("view_image"),
                    "input" to json("""{"path":"/tmp/$file.png"}"""),
                    "viewedImagePath" to JsonPrimitive("/tmp/$file.png"),
                    "viewedImageDimensions" to json("""{"width":320,"height":640}"""),
                ))
            }
            answers("Checking the results")
            if (!live) ends()
            tell()
        }
        withTestPhone {
            val network = app.getSystemService(ConnectivityManager::class.java)
            shadowOf(network).setActiveNetworkInfo(ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED, ConnectivityManager.TYPE_WIFI, 0, true, NetworkInfo.State.CONNECTED))
            val host = join(mac)
            follow("vitacode://threads/${host.id}/t")
            until("the conversation") { sees("Checking the results") }
            fun saved() = PictureFiles.copies(app, host.id).walk().filter { it.isFile && it.extension == "webp" }.toList()
            if (live) {
                until("both private copies", 8_000) { saved().size == files.size }
                removed.set(true)
                graph.assets.clear()
                SingletonImageLoader.get(app).memoryCache?.clear()
            }
            tap("Screenshots")
            until("the chat menu") { "Gallery" in words() }
            tap("Gallery")
            if (!live) {
                until("one retry for the missing screenshots") { sees("2 pictures unavailable") }
                turn(350)
                assertEquals(1, words().count { it == "Try again" })
                shot("gallery-missing")
                back()
                until("back in chat") { sees("Checking the results") && !sees("2 pictures unavailable") }
                tap("Chat gallery")
                until("the header offers the same retry") { sees("2 pictures unavailable") && sees("Try again") }
                assertTrue(words().toString(), !sees("No pictures yet"))
                turn(350)
                shot("gallery-header-retry")
                removed.set(false)
                tap("Try again")
            }
            until("the saved screenshots") { files.keys.all { sees("$it.png,") } && saved().size == files.size }
            // The first draw starts Coil's fade. A cache entry alone cannot prove that the tile rendered.
            val root = activity.window.decorView
            val frame = Bitmap.createBitmap(root.width / 3, root.height / 3, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(frame).apply { scale(1f / 3, 1f / 3) }
            val pixels = IntArray(frame.width * frame.height)
            try {
                until("both distinct screenshot colors in Gallery", 5_000) {
                    root.draw(canvas)
                    frame.getPixels(pixels, 0, frame.width, 0, 0, frame.width, frame.height)
                    files.values.all { color ->
                        pixels.any { abs(Color.red(it) - Color.red(color)) < 22 && abs(Color.green(it) - Color.green(color)) < 22 && abs(Color.blue(it) - Color.blue(color)) < 22 }
                    }
                }
                turn(500)
            } finally {
                shot(if (live) "gallery-after-cleanup" else "gallery-after-retry")
                frame.recycle()
            }
            assertEquals("one download per file", files.size, fetches.get())
            assertTrue(saved().all { android.graphics.BitmapFactory.decodeFile(it.path) != null })
            assertTrue(words().toString(), !sees("unavailable") && !sees("no longer on"))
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
            try {
                until("the chat on Home") { sees("The chart") }
                follow("vitacode://threads/${host.id}/t")
                until("first attempt") { fetches.get() > 0 }
                check(host.id, fetches, revision)
            } catch (failure: AssertionError) {
                shot("failed-chart-$failures")
                throw AssertionError("After ${fetches.get()} requests and ${mac.asked("assets.createUrl").size} signatures: ${failure.message}", failure)
            }
        }
    }
}
