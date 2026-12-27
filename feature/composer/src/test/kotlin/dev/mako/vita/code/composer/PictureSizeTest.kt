package dev.mako.vita.code.composer

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import dev.mako.vita.code.data.AttachmentFiles
import dev.mako.vita.code.data.UploadLimit
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** How large a picture leaves the phone. The decoder goes by the bytes, so a JPEG can stand in for HEIC, which the JVM can't read. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PictureSizeTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val files by lazy { AttachmentFiles(folder.root) }

    private fun photo(format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG): File = files.create("heic").also { file ->
        val bitmap = Bitmap.createBitmap(2_400, 1_800, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(format, 80, it) }
        bitmap.recycle()
    }

    private suspend fun added(copy: File, type: String = "image/heic", resize: Boolean = true) = finish(files, copy, "IMG_1.heic", type, null, resize, UploadLimit(50_000_000))

    private fun sizeOf(file: File) = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(file.path, it) }.let { it.outWidth to it.outHeight }

    @Test
    fun `a HEIC photo is made small like a JPEG unless somebody wants it whole`() = runBlocking {
        val small = added(photo())
        assertEquals("image/jpeg" to "IMG_1.jpg", small.mimeType to small.name)
        assertEquals(2_000 to 1_500, sizeOf(files.of(small)))
        assertEquals("the original is not kept", 1, folder.root.listFiles()!!.size)
        assertEquals(2_400 to 1_800, sizeOf(files.of(added(photo(), resize = false))))
        // It may move, and a still would not.
        assertEquals(2_400 to 1_800, sizeOf(files.of(added(photo(Bitmap.CompressFormat.WEBP_LOSSY), "image/webp"))))
    }

    @Test
    fun `photos added together are decoded one after the other`() = runBlocking {
        val copies = List(6) { photo() }
        // Robolectric's decoder has to be set up by one thread alone.
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(copies.first())).recycle()
        pictureTurns.acquire()
        val adding = copies.map { copy -> async(Dispatchers.Default) { added(copy) } }
        try {
            delay(1_000)
            assertTrue("each waits for its turn", adding.none { it.isCompleted })
            assertEquals("nothing is written meanwhile", 6, folder.root.listFiles()!!.size)
        } finally {
            pictureTurns.release()
        }
        for (one in adding.awaitAll()) assertEquals(2_000 to 1_500, sizeOf(files.of(one)))
        assertEquals(1, pictureTurns.availablePermits)
        assertEquals(6, folder.root.listFiles()!!.size)
    }
}
