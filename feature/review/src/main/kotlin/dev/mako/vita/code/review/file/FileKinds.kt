package dev.mako.vita.code.review.file

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.review.Glyphs
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.ToldException
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.protocol.readResponse
import dev.mako.vita.protocol.review.Preview
import dev.mako.vita.protocol.review.joinPath
import dev.mako.vita.protocol.review.previewOf
import dev.mako.vita.protocol.take
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.URLEncoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody

private const val Note = Icons.Contents
private const val Braces = Icons.Braces
private const val Code = Icons.Code
private const val Untyped = "application/octet-stream"

fun fileIcon(name: String): String = when (previewOf(name)) {
    Preview.Image, Preview.Svg -> Icons.Image
    Preview.Video -> Glyphs.Play
    Preview.Markdown, Preview.Pdf, Preview.Epub -> Note
    Preview.Html -> Icons.Globe
    Preview.Zip -> Icons.Archive
    else -> when (name.substringAfterLast('.', "").lowercase()) {
        "json", "jsonc", "yml", "yaml", "toml", "ini", "xml", "plist" -> Braces
        "txt", "log", "lock", "" -> Icons.File
        "sh", "bash", "zsh", "fish" -> Icons.Terminal
        else -> if (previewOf(name) == Preview.Text) Code else Icons.File
    }
}

/** A file of a working copy, as the machine hands it out. Without a thread it is named by its folder. */
fun workspaceAsset(environmentId: String, cwd: String, path: String, threadId: String?, download: Boolean = false): AssetRef {
    val whole = joinPath(cwd, path)
    val kind = previewOf(path)
    val fields = if (threadId == null) {
        mapOf("_tag" to "draft-workspace-file", "cwd" to cwd, "path" to path, "disposition" to if (download) "attachment" else null)
    } else {
        // Only media, or a file outside the folder, goes the way that allows any place on the machine.
        val anywhere = download || kind == Preview.Video || kind == Preview.Audio || kind == Preview.Zip || path.startsWith("/")
        mapOf("_tag" to if (anywhere) "media-file" else "workspace-file", "threadId" to threadId, "path" to whole, "disposition" to if (download) "attachment" else null)
    }
    return AssetRef(environmentId, JsonObject(fields.filterValues { it != null }.mapValues { JsonPrimitive(it.value) }))
}

fun attachmentAsset(environmentId: String, id: String, name: String, mimeType: String) = AssetRef(environmentId, JsonObject(mapOf(
    "_tag" to JsonPrimitive("attachment"), "attachmentId" to JsonPrimitive(id), "fileName" to JsonPrimitive(name.take(255)), "mimeType" to JsonPrimitive(mimeType.take(100)), "disposition" to JsonPrimitive("inline"),
)))

/** The page of the machine that shows a book, with the book's address behind the hash. */
fun bookPage(assetUrl: String, name: String): String? {
    val origin = assetUrl.split('/').take(3).joinToString("/")
    val path = assetUrl.removePrefix(origin)
    if (!path.startsWith("/api/assets/")) return null
    return "$origin/epub-preview.html#file=${URLEncoder.encode(path, "UTF-8")}&name=${URLEncoder.encode(name, "UTF-8")}"
}

class TooLargeException(val bytes: Long, val exact: Boolean = true) : IOException("The file is too large")

private suspend fun <T> Call.readFile(read: CoroutineScope.(ResponseBody) -> T): T = readResponse { response ->
    if (!response.isSuccessful) throw ToldException(if (response.code == 404 || response.code == 410) say(R.string.review_file_gone) else say(R.string.review_file_load_failed, response.code))
    read(response.body)
}

/** The bytes at a signed address, at most [limit] of them. With [cut] a longer file is cut there. */
suspend fun download(http: OkHttpClient, url: String, limit: Long, cut: Boolean = false, onProgress: (Long, Long) -> Unit = { _, _ -> }): ByteArray {
    val request = Request.Builder().url(url).apply { if (cut) header("Range", "bytes=0-$limit") }.build()
    return http.newCall(request).readFile { body ->
        val total = body.contentLength()
        if (!cut && total > limit) throw TooLargeException(total)
        val out = java.io.ByteArrayOutputStream(if (total in 1..limit) total.toInt() else 32_768)
        val input = body.byteStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            if (cut && out.size() + count > limit) { out.write(buffer, 0, (limit - out.size()).toInt()); break }
            out.write(buffer, 0, count)
            if (out.size() > limit) throw TooLargeException(out.size().toLong())
            onProgress(out.size().toLong(), total)
        }
        out.toByteArray()
    }
}

/** Saves to a file instead of memory. */
suspend fun downloadTo(http: OkHttpClient, url: String, target: File, limit: Long = Long.MAX_VALUE, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
    http.newCall(Request.Builder().url(url).build()).readFile { body ->
        target.parentFile?.mkdirs()
        val total = body.contentLength()
        if (total > limit) throw TooLargeException(total)
        var done = 0L
        target.outputStream().use { out ->
            val input = body.byteStream()
            val buffer = ByteArray(128 * 1024)
            while (true) {
                ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                // A chunked or decompressed response may never report its length.
                if (done > limit - count) throw TooLargeException(done + count, exact = false)
                out.write(buffer, 0, count)
                done += count
                onProgress(done, total)
            }
        }
    }
}

fun mimeOf(name: String, known: String? = null): String {
    val type = known?.takeIf { it.isNotBlank() && it != Untyped } ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: return Untyped
    // Android takes TypeScript for film. Under any other type than this one it would also save the file with a second ending.
    return if (type.startsWith("video/") && previewOf(name, type) == Preview.Text) Untyped else type
}

/** Puts a file into the phone's Downloads, or its picture and film library. */
suspend fun saveToPhone(context: Context, name: String, mimeType: String, write: suspend (java.io.OutputStream) -> Unit): Uri = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val (collection, folder) = when {
        mimeType.startsWith("image/") -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_PICTURES
        mimeType.startsWith("video/") -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_MOVIES
        else -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to Environment.DIRECTORY_DOWNLOADS
    }
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name.replace('/', '_'))
        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
        put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = resolver.insert(collection, values) ?: throw ToldException(say(R.string.review_no_new_file))
    try {
        resolver.openOutputStream(uri)!!.use { write(it) }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        uri
    } catch (error: Throwable) {
        resolver.delete(uri, null, null)
        throw error
    }
}
