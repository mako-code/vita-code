package dev.mako.vita.code.data

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OutsideTest {
    private val context = RuntimeEnvironment.getApplication()
    private val phone = shadowOf(context)

    @Test fun noPackageNamesOrTypesEvenBeforeFetching() = runBlocking {
        for (share in listOf(false, true)) {
            for (name in listOf("a.apk", ".APK", "a.ApKs.. ", "a.apKm.jpg", "a.pdf.XAPK ", "a%252eapk", "a.apk." + "a".repeat(200))) {
                context.sendOutside(name, "image/png", share) { error(name) }
            }
            for (type in listOf("Application/Vnd.Android.Package-Archive ; x=1", "application/x-apk", "application/apks", "application/x-xapk")) {
                context.sendOutside("picture.png", type, share) { error(type) }
            }
        }
        assertNull(phone.nextStartedActivity)
        assertEquals("Vita Code doesn’t install apps from chats.", ShadowToast.getTextOfLatestToast())
    }

    private fun File.archive(entry: String) = ZipOutputStream(outputStream()).use {
        it.putNextEntry(ZipEntry(entry))
        it.write(byteArrayOf(1, 2, 3))
    }

    @Test fun noReadGrantForDisguisedPackagesInOpenOrShare() = runBlocking {
        for (share in listOf(false, true)) {
            context.sendOutside("sun.png", "image/png", share) { it.archive("AndroidManifest.xml") }
            context.sendOutside("split.zip", "application/zip", share) { it.archive("app/base.apk") }
            context.sendOutside("text.txt", "text/plain", share) { it.writeText("PK\u0003\u0004broken") }
            context.sendOutside("app.jpg", "image/jpeg", share) {
                it.writeBytes("imagePK\u0005\u0006".toByteArray() + ByteArray(18) { 1 })
            }
            context.sendOutside("report", "text/plain", share, "https://example.org/a.apk#filename=report") { error("package URL") }
            context.sendOutside("report", "text/plain", share, "data:application/vnd.android.package-archive,abc") { error("data URL") }
            assertNull(phone.nextStartedActivity)
            assertTrue(File(context.cacheDir, "outgoing").listFiles().orEmpty().isEmpty())
        }
    }

    @Test fun webAndMarkdownLinksCannotNameAnInstallerOrGrantAUri() {
        for (link in listOf("https://example.org/a%2eApK?x", "https://example.org/a?name=a.xapk.jpg", "content://files/abc", "file:///test", "intent://open#Intent;end", "data:application/vnd.android.package-archive,abc")) {
            context.openLink(link)
            assertNull(link, phone.nextStartedActivity)
        }
        context.openLink("https://example.org/report")
        assertEquals("https://example.org/report", phone.nextStartedActivity.dataString)
    }

    /** The record points at the first directory. A reader counting back from the end sees the other. */
    private fun File.twoDirectories(entry: String) {
        archive(entry)
        val bytes = readBytes()
        val end = bytes.size - 22
        val directory = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(end + 16)
        val second = bytes.copyOfRange(directory, end)
        "x".repeat(entry.length).toByteArray().copyInto(second, 46)
        writeBytes(bytes.copyOf(end) + second + bytes.copyOfRange(end, bytes.size))
    }

    @Test fun conflictingOffsetsNeverProduceAGrant() = runBlocking {
        for (entry in listOf("AndroidManifest.xml", "unremarkable.txt")) {
            for (share in listOf(false, true)) {
                context.sendOutside("picture.png", "*/*", share) { it.twoDirectories(entry) }
                assertNull(phone.nextStartedActivity)
            }
        }
        assertTrue(File(context.cacheDir, "outgoing").listFiles().orEmpty().isEmpty())
    }

    @Test fun evenTextNeedsToBeTextAllTheWayThrough() {
        val file = File(context.cacheDir, "report.pdf")
        for (suffix in listOf(byteArrayOf(0), byteArrayOf(0xc3.toByte()), byteArrayOf(1))) {
            file.writeBytes("a".repeat(18_000).toByteArray() + suffix)
            assertEquals("application/octet-stream", file.outsideType())
        }
    }

    // FileProvider caches the root for this authority. Keep all successful grants in one application.
    @Test fun onlyContentChoosesTheHandlerAndEveryCopyHasItsOwnReadGrant() = runBlocking {
        val grants = mutableSetOf<Uri>()
        fun checked(intent: Intent, type: String): Uri {
            assertEquals(type, intent.type)
            assertEquals(type, intent.clipData!!.description.getMimeType(0))
            val uri = intent.clipData!!.getItemAt(0).uri!!
            assertTrue("A new copy must have a new grant even for the same name", grants.add(uri))
            assertEquals(type, context.contentResolver.getType(uri))
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
            return uri
        }
        context.sendOutside("words.jpg", "*/*", false) { it.writeText("PK is text. A file mentioning AndroidManifest.xml.") }
        val open = phone.nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, open.action)
        assertEquals(open.data, checked(open, "text/plain"))
        context.sendOutside("photo.pdf", "application/*", false) { file ->
            val image = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        }
        checked(phone.nextStartedActivity, "image/png")
        context.sendOutside("photo.jpg", "image/jpeg", false) { file ->
            val header = "%PDF-1.4\n"
            val catalog = "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n"
            val pages = "2 0 obj\n<< /Type /Pages /Count 0 /Kids [] >>\nendobj\n"
            val offset = header.length + catalog.length
            file.writeText(header + catalog + pages + "xref\n0 3\n0000000000 65535 f \n0000000009 00000 n \n" +
                "${offset.toString().padStart(10, '0')} 00000 n \ntrailer\n<< /Size 3 /Root 1 0 R >>\nstartxref\n${offset + pages.length}\n%%EOF\n")
        }
        checked(phone.nextStartedActivity, "application/pdf")
        for (zip in listOf(false, true)) {
            fun write(file: File) {
                if (zip) file.archive("report.txt") else file.writeBytes(byteArrayOf(0, 1, 2, 3))
            }
            context.sendOutside("report.png", "image/png", false, write = ::write)
            assertNull(phone.nextStartedActivity)
            assertEquals("You can save or share this file.", ShadowToast.getTextOfLatestToast())
            context.sendOutside("report.png", "*/*", true, write = ::write)
            val send = phone.nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
            assertEquals(Intent.ACTION_SEND, send.action)
            val uri = checked(send, "application/octet-stream")
            assertEquals(uri, send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
            assertTrue(uri.lastPathSegment!!.endsWith(".bin"))
        }
    }
}
