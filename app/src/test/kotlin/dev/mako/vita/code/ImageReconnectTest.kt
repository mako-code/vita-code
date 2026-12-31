package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.KnownPictures
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.PictureFiles
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.review.ForgeMedia
import dev.mako.vita.code.review.ForgePlace
import dev.mako.vita.code.review.MediaView
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.thread.CardPictures
import dev.mako.vita.code.ui.AssetImage
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.PictureSource
import dev.mako.vita.protocol.SeenPicture
import dev.mako.vita.protocol.review.Forge
import java.io.File
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.util.DataSource

/** Pictures that failed, and what brings each of them back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageReconnectTest {
    private val path = "/api/assets/key/chart.png"
    private val revision = System.nanoTime()

    private fun drawn(color: Int = Color.CYAN) = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
    private fun picture() = Buffer().let { body ->
        drawn().compress(Bitmap.CompressFormat.PNG, 100, body.outputStream())
        MockResponse.Builder().setHeader("Content-Type", "image/png").body(body).build()
    }

    private fun link(to: String = path, named: Boolean = true) =
        json("""{"relativeUrl":"$to","expiresAt":${System.currentTimeMillis() + 600_000}${if (named) ""","fileRevision":"$revision"""" else ""}}""")

    private fun Phone.away(mac: StandInMac, host: EnvironmentConnection) {
        mac.away = true
        until("the computer is away") { host.link.value != Link.Online }
    }

    private fun Phone.back(mac: StandInMac, host: EnvironmentConnection) {
        mac.away = false
        host.wake()
        until("the computer is back") { host.link.value == Link.Online }
    }

    private fun Phone.decoded() = SingletonImageLoader.get(app).memoryCache?.keys?.any { revision.toString() in it.key } == true

    private fun Phone.show(content: @Composable () -> Unit) = activity.setTestContent {
        VitaTheme(true) { CompositionLocalProvider(LocalGraph provides graph) { content() } }
    }

    private fun seen(name: String, at: Long = 1) =
        SeenPicture(PictureSource.File("t", "/tmp/$name.png"), "$name.png", name, at, at, name, size = MediaSize(256, 256), shown = true, said = "About $name")

    private fun Phone.know(host: EnvironmentConnection, vararg pictures: SeenPicture, lost: Map<String, Long> = emptyMap()) = runBlocking {
        graph.environments.pictures.update(ThreadKey(host.id, "t")) { KnownPictures("t", upTo = System.currentTimeMillis(), pictures = pictures.toList(), lost = lost) }
    }

    private fun Phone.copyOf(host: EnvironmentConnection, picture: SeenPicture) = PictureFiles.copy(app, ThreadKey(host.id, "t"), picture.id)

    private fun File.fill(color: Int = Color.CYAN) {
        parentFile!!.mkdirs()
        outputStream().use { drawn(color).compress(Bitmap.CompressFormat.WEBP_LOSSY, 84, it) }
    }

    private fun connected(check: Phone.(StandInMac, EnvironmentConnection) -> Unit) = StandInMac().use { mac ->
        Talk(mac, "t", "The orchard").apply { turn("How many trees?", "Twelve"); tell() }
        withTestPhone { check(mac, join(mac)) }
    }

    @Test fun `a picture on a Home card comes back with its computer`() = connected { mac, host ->
        mac.answers["assets.createUrl"] = { link() }
        mac.pages[path] = { picture() }
        // Give this disk test its own cache key, even if a previous viewer is still closing.
        val chart = seen("offline-$revision")
        know(host, chart)
        away(mac, host)
        show { CardPictures(host.id, "t", Modifier.fillMaxWidth()) }
        elapsed(800)
        assertFalse(copyOf(host, chart).exists())
        back(mac, host)
        until("the card's own copy", 8_000) { copyOf(host, chart).isFile }
    }

    @Test fun `a small picture is renewed once and then waits for a new connection`() = connected { mac, host ->
        val fetches = AtomicInteger()
        var there = false
        mac.answers["assets.createUrl"] = { link() }
        // The first is refused, the second is no picture.
        mac.pages[path] = {
            when (fetches.incrementAndGet()) {
                1 -> MockResponse(code = 403)
                2 -> MockResponse.Builder().setHeader("Content-Type", "image/png").body("bad data").build()
                else -> picture()
            }
        }
        show { AssetImage(AssetRef.projectIcon(host.id, "/shop", null), null, Modifier.size(24.dp), onShown = { there = it }) }
        until("one renewal") { fetches.get() == 2 }
        elapsed(600)
        assertEquals(2, fetches.get())
        assertFalse(there)
        away(mac, host)
        back(mac, host)
        until("a new attempt", 8_000) { there }
        assertEquals(3, fetches.get())
    }

    @Test fun `a file preview that failed while away loads without a tap`() = cutOff("chart.png")

    @Test fun `a picture in a Markdown file that failed while away loads without a tap`() = cutOff("README.md")

    /** The link is signed, and then the computer goes while the picture is on its way. */
    private fun cutOff(file: String) = connected { mac, host ->
        mac.answers["projects.readFile"] = { json("""{"relativePath":"README.md","contents":"![Chart](chart.png)"}""") }
        mac.answers["assets.createUrl"] = { if ("chart" in it.toString()) link() else throw Refusal("AssetWorkspaceAssetNotFoundError", "Not found") }
        val fetches = AtomicInteger()
        val gone = CountDownLatch(1)
        mac.pages[path] = {
            if (fetches.incrementAndGet() == 1) { gone.await(20, TimeUnit.SECONDS); MockResponse(code = 503) } else picture()
        }
        workspace.fromMain.open(Route.File(host.id, "/shop", file))
        until("the first attempt") { fetches.get() == 1 }
        away(mac, host)
        gone.countDown()
        elapsed(800)
        assertFalse(decoded())
        back(mac, host)
        until("the picture", 8_000) { decoded() }
    }

    @Test fun `a private picture of a pull request is signed when its computer is back`() = forge { mac, host, fetches, show ->
        mac.pages[path] = { fetches.incrementAndGet(); picture() }
        away(mac, host)
        show()
        elapsed(1_000)
        assertEquals(0, fetches.get())
        back(mac, host)
        until("the signed picture", 8_000) { decoded() }
    }

    @Test fun `a private picture that came broken is not read from the disk again`() = forge { mac, _, fetches, show ->
        mac.pages[path] = {
            if (fetches.incrementAndGet() == 1) MockResponse.Builder().setHeader("Content-Type", "image/png").body("bad data").build() else picture()
        }
        show()
        until("good bytes", 8_000) { decoded() }
        assertEquals(2, fetches.get())
    }

    private fun forge(check: Phone.(StandInMac, EnvironmentConnection, AtomicInteger, () -> Unit) -> Unit) = connected { mac, host ->
        // Only somebody signed in may see it, so its plain address leads nowhere.
        mac.pages["/raw/shot.png"] = { MockResponse(code = 404) }
        mac.answers["assets.createUrl"] = { link() }
        val place = ForgePlace(host.id, Forge.GitHub, "${mac.url}/acme/shop/pull/7", "/Users/sam/shop", "acme/shop")
        check(mac, host, AtomicInteger()) { show { MediaView(ForgeMedia("${mac.url}/raw/shot.png", "Shot", false), place) {} } }
    }

    @Test fun `the first picture of a film is asked for with a new link`() = film(reconnect = false) { _, _, _ ->
        until("its length", 8_000) { sees("0:08") }
    }

    @Test fun `the first picture of a film is asked for again after a reconnect`() = film(reconnect = true) { mac, host, restore ->
        elapsed(600)
        assertFalse(sees("0:08"))
        away(mac, host)
        restore()
        back(mac, host)
        until("its length", 8_000) { sees("0:08") }
    }

    private fun film(reconnect: Boolean, check: Phone.(StandInMac, EnvironmentConnection, () -> Unit) -> Unit) = StandInMac().use { mac ->
        val signed = AtomicInteger()
        try {
            // Other consumers can request a URL too. A transfer failure lasts
            // until the computer returns, regardless of how often it was signed.
            val available = AtomicBoolean(!reconnect)
            for (at in 1..2) DataSource.toDataSource("${mac.url}/films/$at.mp4", emptyMap<String, String>()).let { film ->
                if (at == 1) ShadowMediaMetadataRetriever.addException(film, IllegalArgumentException("No film"))
                else {
                    ShadowMediaMetadataRetriever.addMetadata(film, MediaMetadataRetriever.METADATA_KEY_DURATION, "8000")
                    ShadowMediaMetadataRetriever.addScaledFrame(film, 0, 960, 960, drawn())
                }
            }
            mac.answers["assets.createUrl"] = {
                val attempt = signed.incrementAndGet()
                link(if (attempt > 1 && available.get()) "/films/2.mp4" else "/films/1.mp4")
            }
            Talk(mac, "t", "The film").apply { turn("Show me the film", "Here.\n\n![Demo](/tmp/clip.mp4)"); tell() }
            withTestPhone {
                val host = join(mac)
                follow("vitacode://threads/${host.id}/t")
                until("it was signed as often as it failed, and once more if that helps") { signed.get() >= 2 }
                check(mac, host) { available.set(true) }
            }
        } finally {
            ShadowMediaMetadataRetriever.reset()
        }
    }

    @Test fun `the viewer offers another try over the small copy`() = connected { mac, host ->
        val fetches = AtomicInteger()
        val available = AtomicBoolean(false)
        val resource = AssetRef.media(host.id, "t", "/tmp/chart.png").resource
        mac.answers["assets.createUrl"] = {
            if (it["resource"] != resource) throw Refusal("AssetWorkspaceAssetNotFoundError", "Not found")
            link()
        }
        mac.pages[path] = {
            fetches.incrementAndGet()
            if (available.get()) picture() else MockResponse(code = 404)
        }
        // A project icon may load while Home is still visible. It cannot consume a chart attempt.
        assertNull(runBlocking { graph.assets.link(AssetRef.projectIcon(host.id, "/shop", null)) })
        val chart = seen("chart")
        copyOf(host, chart).fill(Color.MAGENTA)
        know(host, chart)
        until("Home") { sees("The orchard") && on("Home") }
        go("Gallery")
        until("the saved copy") { sees("chart.png, About chart") }
        tap(words().first { it.startsWith("chart.png, About chart") })
        // The large image needn't live in the thumbnail cache. Sample what the user sees instead.
        val root = activity.window.decorView
        val pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(pixel).apply { translate(-root.width / 2f, -root.height / 2f) }
        fun center(): Int {
            pixel.eraseColor(Color.TRANSPARENT)
            root.draw(canvas)
            return pixel.getPixel(0, 0)
        }
        until("another try over the saved preview") {
            fetches.get() == 2 && hears("Close") && hears("Try again") && center().let { Color.red(it) > 200 && Color.blue(it) > 200 && Color.green(it) < 40 }
        }
        available.set(true)
        tap("Try again")
        until("the whole picture", 8_000) { hears("Close") && !hears("Try again") && center() == Color.CYAN }
        assertFalse("a full image must not evict thumbnails", decoded())
        assertEquals(3, fetches.get())
    }

    @Test fun `a picture that was gone can be asked for again before the day is over`() = connected { mac, host ->
        mac.answers["assets.createUrl"] = { link() }
        mac.pages[path] = { picture() }
        val here = seen("here", at = 1)
        val gone = seen("gone", at = 2)
        copyOf(host, here).fill()
        know(host, here, gone, lost = mapOf(gone.id to System.currentTimeMillis()))
        until("Home") { sees("The orchard") && on("Home") }
        go("Gallery")
        until("the line about it") { sees("1 picture unavailable") }
        assertFalse(copyOf(host, gone).exists())
        tap("Try again")
        until("the picture is back", 8_000) { copyOf(host, gone).isFile && !sees("1 picture unavailable") }
    }

    @Test fun `a damaged small copy is made anew`() = repairCopy("bad data")

    @Test fun `a thumbnail that has a header but fails to decode is replaced`() = repairCopy("RIFF0000WEBPbroken image")

    private fun repairCopy(contents: String) = connected { mac, host ->
        mac.answers["assets.createUrl"] = { link() }
        mac.pages[path] = { picture() }
        // Give this disk test its own cache key, even if a previous viewer is still closing.
        val chart = seen("damaged-$revision")
        val copy = copyOf(host, chart)
        copy.parentFile!!.mkdirs()
        copy.writeText(contents)
        know(host, chart)
        show { CardPictures(host.id, "t", Modifier.fillMaxWidth()) }
        until("a copy that can be read", 8_000) { copy.isFile && BitmapFactory.decodeFile(copy.path) != null }
    }

    @Test fun `a file without a revision is not taken for the one that was loaded before`() = connected { mac, host ->
        mac.answers["assets.createUrl"] = { link(named = false) }
        val file = AssetRef.workspaceFile(host.id, "t", "/shop/chart.png")
        val attached = AssetRef.attachment(host.id, "chart")
        runBlocking {
            val first = graph.assets.url(file)
            val sent = graph.assets.url(attached)
            assertEquals("rows that show it at the same time share it", first, graph.assets.url(file))
            assertNotEquals("somebody reloads it", first.cacheRevision, graph.assets.url(file, renew = true).cacheRevision)
            val second = graph.assets.url(file)
            ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
            assertEquals("what is shown stays until there is a new one", second, graph.assets.cached(file))
            assertNotEquals("opened again later", second.cacheRevision, graph.assets.url(file).cacheRevision)
            assertEquals("an attachment never changes", sent.cacheRevision, graph.assets.url(attached, renew = true).cacheRevision)
        }
        mac.answers["assets.createUrl"] = { link() }
        runBlocking {
            val named = graph.assets.url(file, renew = true)
            assertTrue(named.signing.isEmpty())
            assertEquals("a named revision is enough", named.cacheRevision, graph.assets.url(file, renew = true).cacheRevision)
        }
    }
}
