package dev.mako.vita.code.thread

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.decode.DataSource
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import dev.mako.vita.code.ui.picture
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the viewer leaves in the memory that the thumbnails of a chat live in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewerMemoryTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val files = mutableListOf<File>()

    // Room for one whole screenshot of 11 MiB next to the thumbnails, but not for two.
    private val loader by lazy {
        ImageLoader.Builder(app).allowHardware(false).diskCache(null)
            .memoryCache { MemoryCache.Builder().maxSizeBytes(16L * 1024 * 1024).build() }.build()
    }
    private val memory get() = loader.memoryCache!!

    @After fun close() {
        loader.shutdown()
        files.forEach { it.delete() }
    }

    private fun file(width: Int, height: Int): File = File.createTempFile("viewer", ".png", app.cacheDir).also { file ->
        files += file
        val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        image.eraseColor(Color.BLUE)
        file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        image.recycle()
    }

    private fun load(request: ImageRequest): SuccessResult = runBlocking { loader.execute(request) } as SuccessResult

    /** As a chat asks for it. Compose sets the size of the place and this precision. */
    private fun thumbnail(file: File, width: Int, height: Int) =
        load(ImageRequest.Builder(app).picture(file, file.path).size(width, height).precision(Precision.INEXACT).build())

    private fun whole(file: File, edge: Int = 2_560) = load(wholePicture(app, file, file.path, "image/png", refresh = false, edge = edge))

    @Test fun `paging through whole pictures keeps every thumbnail of the chat`() {
        val pictures = List(4) { file(1_200, 2_400) }
        pictures.forEach { assertEquals(150, thumbnail(it, 150, 300).image.width) }
        val before = memory.size
        pictures.forEach { file ->
            val shown = whole(file)
            assertEquals("all of its pixels", 1_200 to 2_400, shown.image.width to shown.image.height)
            assertTrue("the thumbnail stands in until then", shown.isPlaceholderCached)
            assertNull("it is not kept in memory", shown.memoryCacheKey)
        }
        assertEquals(before, memory.size)
        pictures.forEach { file ->
            val back = thumbnail(file, 150, 300)
            assertEquals("back in the chat nothing is decoded again", DataSource.MEMORY_CACHE, back.dataSource)
            assertEquals("and the thumbnail is the small one", 150 to 300, back.image.width to back.image.height)
        }
    }

    @Test fun `a picture that memory has whole opens from there`() {
        val icon = file(96, 96)
        thumbnail(icon, 96, 96)
        assertEquals(DataSource.MEMORY_CACHE, whole(icon).dataSource)
    }

    @Test fun `a very large picture is bounded and stays out of memory`() {
        val shown = whole(file(480, 4_800), edge = 1_536)
        assertTrue("${shown.image.height}", shown.image.height in 1_000..1_540)
        assertTrue("its details come from the file", shown.isSampled)
        assertEquals(0L, memory.size)
    }

    @Test fun `the picture of a comparison stays out of memory too`() {
        val file = file(1_200, 2_400)
        val shown = load(viewerPicture(app, file, file.path, refresh = false, standIn = "copy").size(600, 1_200).build())
        assertEquals(600, shown.image.width)
        assertNull(shown.memoryCacheKey)
        assertEquals(0L, memory.size)
    }

    @Test fun `a renewed link replaces the file on disk and keeps its key`() {
        val first = wholePicture(app, "https://mac.example/signed/one", "file-7", "image/png", refresh = false, standIn = "copy")
        val renewed = wholePicture(app, "https://mac.example/signed/two", "file-7", "image/png", refresh = true, standIn = "copy")
        for (request in listOf(first, renewed)) {
            assertEquals("file-7", request.diskCacheKey)
            assertEquals("file-7", request.memoryCacheKey)
            assertEquals("copy", request.placeholderMemoryCacheKey?.key)
            assertEquals(CachePolicy.READ_ONLY, request.memoryCachePolicy)
        }
        assertEquals(CachePolicy.ENABLED, first.diskCachePolicy)
        assertEquals(CachePolicy.WRITE_ONLY, renewed.diskCachePolicy)
    }
}

/** The same with the viewer on the screen. */
@Config(qualifiers = "w411dp-h891dp-420dpi")
class ViewerMemorySceneTest : GalleryScene() {
    @Test fun `a transparent banner keeps both ends and a visible background only inside the image`() = with(stage()) {
        show(shells(), checkout().state())
        val file = File.createTempFile("banner", ".png", graph.context.cacheDir)
        val banner = Bitmap.createBitmap(900, 150, Bitmap.Config.ARGB_8888)
        try {
            Canvas(banner).apply {
                drawRect(0f, 0f, 150f, 150f, Paint().apply { color = Color.BLACK })
                drawRect(750f, 0f, 900f, 150f, Paint().apply { color = Color.WHITE })
            }
            file.outputStream().use { check(banner.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            banner.recycle()
        }
        val image = GalleryImage("banner.png", file = file)
        fun checkPicture(where: String) {
            val y = root.height / 2
            val x = root.width / 2
            fun light(at: Int, line: Int = y) = Color.red(pixels(at, line, 1, 1).single())
            // Coil's crossfade advances on draw, independently of Compose's frame clock.
            until { light(root.width - x / 6) > 240 }
            assertTrue("$where left edge", light(x / 6) < 15)
            assertTrue("$where transparent center", light(x) in 95..162)
            assertTrue("$where outside the image", light(x, y - root.width / 6) < 80)
        }
        try {
            over = {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Thumbnail(host, image.target, "Banner", Modifier.fillMaxWidth().aspectRatio(4f / 3)) { }
                }
            }
            until { image.target.key in host.mediaParts.sizes }
            checkPicture("thumbnail")
            val call = GalleryCall(listOf(image), 0, null)
            host.mediaParts.sizes.remove(image.target.key)
            over = { GalleryView(host, call) }
            until { image.target.key in host.mediaParts.sizes }
            checkPicture("full screen")
        } finally {
            file.delete()
        }
    }

    @Test fun `the open viewer keeps its picture to itself`() = with(stage()) {
        show(shells(), checkout().state())
        val image = GalleryImage("chart.png", file = Shots.chart("chart", 190f))
        val call = GalleryCall(listOf(image), 0, null)
        over = { GalleryView(host, call) }
        // Its size is written down once the picture is there.
        until { image.target.key in host.mediaParts.sizes }
        assertEquals(1_200, host.mediaParts.sizes[image.target.key]?.width)
        val keys = SingletonImageLoader.get(graph.context).memoryCache?.keys.orEmpty().map { it.key }
        assertTrue("$keys", image.target.key !in keys)
    }
}
