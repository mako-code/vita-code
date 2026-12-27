package dev.mako.vita.code.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import dev.mako.vita.code.core.R
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.util.UUID
import java.util.zip.ZipException
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class OutgoingFiles : FileProvider()

private val PackageEnding = Regex("""\.(?:apks?|apkm|xapk)(?![a-z0-9])""", RegexOption.IGNORE_CASE)
private val PackageType = Regex("""(?:android[.-]package|(?:^|[/+.-])(?:apks?|apkm|xapk)(?:$|[+.;\s-]))""", RegexOption.IGNORE_CASE)

private fun packageNameOrType(name: String, type: String): Boolean {
    if (PackageType.containsMatchIn(type)) return true
    var value = name
    repeat(4) {
        if (PackageEnding.containsMatchIn(value)) return true
        val decoded = Uri.decode(value)
        if (decoded == value) return false
        value = decoded
    }
    return true // Do not pass an address whose name is still hidden.
}

private const val Binary = "application/octet-stream"

/** An archive never goes to Open. For Share, first make sure every reader will see the same directory.
 * Only accept a single disk and a single end record. Ambiguous, truncated and ZIP64 archives stay here.
 */
private fun File.archiveType(): String? = try {
    ZipFile(this).use { zip ->
        if (zip.getEntry("AndroidManifest.xml") != null || zip.entries().asSequence().any {
                it.name.substringAfterLast('/').equals("AndroidManifest.xml", true) || PackageEnding.containsMatchIn(it.name)
            }) null else Binary
    }
} catch (_: ZipException) {
    null
}

/** No file name, extension, advertised type or URL participates in choosing the handler. */
internal fun File.outsideType(): String? {
    RandomAccessFile(this, "r").use { input ->
        val size = input.length()
        val end = ByteBuffer.allocate(minOf(size, 22L + 65_535).toInt()).order(ByteOrder.LITTLE_ENDIAN)
        val start = size - end.capacity()
        input.seek(start)
        input.readFully(end.array())
        var zip = false
        for (i in 0..end.capacity() - 4) {
            if (end.getInt(i) != 0x06054b50) continue
            if (zip || i + 22 > end.capacity() || i + 22 + (end.getShort(i + 20).toInt() and 0xffff) != end.capacity()) return null
            val bytes = end.getInt(i + 12).toLong() and 0xffffffffL
            val offset = end.getInt(i + 16).toLong() and 0xffffffffL
            if (end.getInt(i + 4) != 0 || end.getShort(i + 8) != end.getShort(i + 10) ||
                end.getShort(i + 10).toInt() == -1 || offset + bytes != start + i) return null
            zip = true
        }
        if (zip) return archiveType()
        input.seek(0)
        if (size >= 4 && input.readInt() == 0x504b0304) return null
        input.seek(0)
        val header = ByteArray(minOf(8L, size).toInt()).also(input::readFully).toString(Charsets.ISO_8859_1)
        if (header.startsWith("%PDF-")) {
            val tail = end.array().toString(Charsets.ISO_8859_1).trimEnd()
            return if (header.matches(Regex("""%PDF-(1\.[0-7]|2\.0)""")) && "startxref" in tail && tail.endsWith("%%EOF")) "application/pdf" else Binary
        }
    }

    val image = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    inputStream().use { BitmapFactory.decodeStream(it, null, image) }
    if (image.outWidth > 0 && image.outHeight > 0) when (val type = image.outMimeType) {
        "image/png", "image/jpeg", "image/gif", "image/webp", "image/heif", "image/avif", "image/bmp" -> return type
    }
    // Read through a local descriptor. A page, playlist or path must not choose a network source.
    try {
        MediaMetadataRetriever().use { reader ->
            inputStream().use { reader.setDataSource(it.fd) }
            val type = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
            when (type) {
                "audio/mpeg", "audio/mp4", "audio/ogg", "audio/flac", "audio/wav", "audio/aac", "audio/webm" ->
                    if (reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes") return type
                "video/mp4", "video/webm", "video/3gpp", "video/x-matroska" ->
                    if (reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes") return type
            }
        }
    } catch (_: RuntimeException) {
        // The metadata reader rejects non-media files.
    }
    // A readable prefix says nothing about the rest. Reject invalid UTF-8 and binary controls anywhere.
    if (length() !in 1..4_194_304) return Binary
    try {
        java.io.InputStreamReader(inputStream(), Charsets.UTF_8.newDecoder()).use { reader ->
            val part = CharArray(8192)
            while (true) {
                val n = reader.read(part)
                if (n < 0) return "text/plain"
                for (i in 0 until n) if (part[i].isISOControl() && part[i] !in "\t\r\n") return Binary
            }
        }
    } catch (_: CharacterCodingException) {
        return Binary
    }
}

/** FileProvider also reports a type inferred from the extension. Keep that in step with the intent. */
private fun File.namedFor(mime: String): File {
    val types = MimeTypeMap.getSingleton()
    if (mime != Binary && types.getMimeTypeFromExtension(extension.lowercase()) == mime) return this
    val suffix = if (mime == Binary) "bin" else types.getExtensionFromMimeType(mime) ?: throw IOException()
    val target = fileIn(parentFile!!, "$name.$suffix")
    if (!renameTo(target)) throw IOException()
    return target
}

private fun Context.refused(reason: Int = R.string.core_chat_package) = Toast.makeText(this, reason, Toast.LENGTH_LONG).show()

/** Web links carry no grants. In particular a link cannot substitute a content URI or an intent. */
fun Context.openLink(address: String) {
    val uri = Uri.parse(address)
    val allowed = when (uri.scheme?.lowercase()) {
        "http", "https" -> !uri.host.isNullOrBlank()
        "mailto", "tel" -> true
        else -> false
    }
    if (!allowed || packageNameOrType(address, "")) return refused()
    startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

suspend fun Context.sendOutside(name: String, type: String, share: Boolean, address: String? = null, write: suspend (File) -> Unit) {
    var reason = R.string.core_chat_package
    val intent = outsideIntent(name, type, share, address, { reason = R.string.core_file_save_share }, write) ?: return refused(reason)
    startActivity(intent)
}

/**
 * The only read grant for opening or sharing a file. Never grant a mutable download, draft or gallery entry.
 * Each writer closes a fresh private copy before inspection. Its URI is never reused, even after cleanup.
 * Explicit Save is separate and grants nothing.
 */
suspend fun Context.outsideIntent(
    name: String, type: String, share: Boolean, address: String? = null,
    unsupported: () -> Unit = {}, write: suspend (File) -> Unit,
): Intent? =
    withContext(Dispatchers.IO) {
        val data = address?.startsWith("data:", true) == true
        val source = if (data) address?.substringBefore(',') else address
        if (packageNameOrType(name, type) || packageNameOrType(fileName(name), "") ||
            source != null && packageNameOrType(source, if (data) source.drop(5) else "")) return@withContext null
        val root = File(cacheDir, "outgoing")
        val folder = File(root, UUID.randomUUID().toString())
        var handed = false
        try {
            root.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000 }?.forEach { it.deleteRecursively() }
            if (!folder.mkdirs()) throw IOException()
            val file = fileIn(folder, name)
            write(file)
            val mime = file.outsideType() ?: return@withContext null
            if (!share && mime == Binary) {
                unsupported()
                return@withContext null
            }
            val uri = FileProvider.getUriForFile(this@outsideIntent, "$packageName.outgoing", file.namedFor(mime))
            val intent = if (share) Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                else Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            intent.clipData = ClipData(null, arrayOf(mime), ClipData.Item(uri))
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val outgoing = if (share) Intent.createChooser(intent, null) else intent
            handed = true
            outgoing.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } finally {
            if (!handed) folder.deleteRecursively()
        }
    }
