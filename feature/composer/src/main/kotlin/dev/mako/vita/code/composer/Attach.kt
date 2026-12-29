package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Language
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.AttachmentFiles
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.MaxAttachments
import dev.mako.vita.protocol.readResponse
import dev.mako.vita.protocol.MessageMaxChars
import dev.mako.vita.protocol.isLargePaste
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.pastedTextName
import dev.mako.vita.protocol.review.Preview
import dev.mako.vita.protocol.review.previewOf
import dev.mako.vita.protocol.ConnectWords
import dev.mako.vita.protocol.statusError
import dev.mako.vita.code.data.DirectFileBytes
import dev.mako.vita.code.data.Upload
import dev.mako.vita.code.data.UploadLimit
import dev.mako.vita.code.data.UsualFileBytes
import dev.mako.vita.code.data.sizeText
import dev.mako.vita.code.data.uploadLimit
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.sqrt
import okhttp3.Request

private const val MaxImageBytes = 10L * 1024 * 1024
private const val LongEdge = 2_000
/** The most of a picture that is decoded when somebody wants it whole. It takes four bytes a pixel, so 192 MB. */
private const val MostPixels = 48_000_000L

/** A whole picture is large while it is made small, and many can be added at once. */
internal val pictureTurns = Semaphore(1)
private val wireImages = setOf("image/gif", "image/jpeg", "image/png", "image/webp")

internal class AttachException(message: String) : Exception(message)

/** The most a machine takes for one file now, or null when it takes pictures only. */
internal fun EnvironmentConnection?.fileLimit(): UploadLimit? = if (this == null) UploadLimit(UsualFileBytes) else uploadLimit()

/** Says how large the file is, and what would let it through when only the way to the computer is too narrow. */
private fun tooLarge(name: String, size: Long, limit: UploadLimit): AttachException {
    val words = ConnectWords.current
    return AttachException(
        if (limit.direct || size > DirectFileBytes) Language.resources.getString(R.string.composer_is_the_limit_is, name, formatBytes(size), sizeText(if (limit.direct) limit.bytes else DirectFileBytes))
        else if (limit.overConnect) words.fileNeedsDirect(name, formatBytes(size), sizeText(limit.bytes), sizeText(DirectFileBytes))
        else words.fileNeedsDirectHere(name, formatBytes(size), sizeText(limit.bytes), sizeText(DirectFileBytes)),
    )
}

/** File providers and chunked responses need not supply an accurate length. */
private fun CoroutineScope.copyToDraft(input: InputStream, copy: File, name: String, size: Long, limit: UploadLimit) {
    if (size > limit.bytes) throw tooLarge(name, size, limit)
    copy.outputStream().use { output ->
        val buffer = ByteArray(64 * 1024)
        var copied = 0L
        while (true) {
            ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            copied += count
            if (copied > limit.bytes) throw tooLarge(name, copied, limit)
            output.write(buffer, 0, count)
        }
    }
}

/** Copies something from another app into ours and makes it fit what machines accept. */
internal suspend fun importUri(context: Context, files: AttachmentFiles, uri: Uri, resize: Boolean, limit: UploadLimit?): DraftFile = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    var name = ""
    var size = 0L
    runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) {
                name = it.getString(0).orEmpty()
                size = if (it.isNull(1)) 0 else it.getLong(1)
            }
        }
    }
    name = name.ifBlank { uri.lastPathSegment?.substringAfterLast('/').orEmpty() }.trim().ifBlank { "file" }.take(255)
    val type = (resolver.getType(uri) ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream").lowercase()
        // Android takes TypeScript for film.
        .let { if (it.startsWith("video/") && previewOf(name, it) == Preview.Text) "application/octet-stream" else it }
    // A large file is not copied for nothing.
    if (limit != null && size > limit.bytes && !type.startsWith("image/")) throw tooLarge(name, size, limit)
    val copy = files.create(name.substringAfterLast('.', "").lowercase().filter { it.isLetterOrDigit() }.take(8))
    try {
        val stream = resolver.openInputStream(uri) ?: throw AttachException(Language.resources.getString(R.string.composer_could_not_be_read, name))
        // A picture can be reduced after import. A document has to fit unchanged.
        val bound = if (type.startsWith("image/")) UploadLimit(DirectFileBytes) else limit ?: UploadLimit(UsualFileBytes)
        stream.use { input -> copyToDraft(input, copy, name, size, bound) }
        finish(files, copy, name, type, uri.toString(), resize, limit)
    } catch (error: CancellationException) {
        copy.delete()
        throw error
    } catch (error: AttachException) {
        copy.delete()
        throw error
    } catch (error: Exception) {
        copy.delete()
        throw AttachException(Language.resources.getString(R.string.composer_could_not_be_read, name))
    } catch (error: OutOfMemoryError) {
        copy.delete()
        throw AttachException(Language.resources.getString(R.string.composer_could_not_be_read, name))
    }
}

/** Decides what a copied file is, and shrinks pictures that are larger than anyone needs. */
internal suspend fun finish(files: AttachmentFiles, copy: File, name: String, type: String, origin: String?, resize: Boolean, limit: UploadLimit?): DraftFile = withContext(Dispatchers.IO) {
    if (copy.length() == 0L) throw AttachException(Language.resources.getString(R.string.composer_is_empty, name))
    if (!type.startsWith("image/") || type == "image/svg+xml") {
        if (limit == null) throw AttachException(Language.resources.getString(R.string.composer_this_computer_takes_pictures_only_update_t3))
        if (copy.length() > limit.bytes) throw tooLarge(name, copy.length(), limit)
        return@withContext DraftFile(name = name, mimeType = type, sizeBytes = copy.length(), file = copy.name, origin = origin)
    }
    var width = 0
    var height = 0
    val readable = runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(copy)) { decoder, info, _ ->
            width = info.size.width
            height = info.size.height
            decoder.setTargetSampleSize(maxOf(1, maxOf(width, height) / 64))
        }.recycle()
    }.isSuccess
    if (!readable) throw AttachException(Language.resources.getString(R.string.composer_is_not_a_picture_this_phone_can, name))
    val fits = type in wireImages && copy.length() <= MaxImageBytes
    // One that moves, or may move, would stand still. Any other, such as HEIC from a camera, is made small like a JPEG.
    val large = resize && maxOf(width, height) > LongEdge && type != "image/gif" && type != "image/webp"
    if (fits && !large) return@withContext DraftFile(name = name, mimeType = type, sizeBytes = copy.length(), file = copy.name, image = true, origin = origin)
    val whole = sqrt(minOf(1.0, MostPixels.toDouble() / (width.toLong() * height)))
    var edge = if (large || copy.length() > MaxImageBytes) LongEdge else (maxOf(width, height) * whole).toInt()
    val keepPng = type == "image/png" && copy.length() <= MaxImageBytes
    pictureTurns.withPermit { while (true) {
        ensureActive()
        val scale = (edge.toFloat() / maxOf(width, height)).coerceAtMost(1f)
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(copy)) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSize((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
        }
        val next = files.create(if (keepPng) "png" else "jpg")
        try {
            val encoded = next.outputStream().use { bitmap.compress(if (keepPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 85, it) }
            if (!encoded || next.length() == 0L) throw AttachException(Language.resources.getString(R.string.composer_could_not_be_read, name))
        } catch (error: Throwable) {
            next.delete()
            throw error
        } finally {
            bitmap.recycle()
        }
        if (next.length() <= MaxImageBytes) {
            copy.delete()
            val mime = if (keepPng) "image/png" else "image/jpeg"
            val renamed = if (mime == type) name else name.substringBeforeLast('.') + ".jpg"
            return@withContext DraftFile(name = renamed, mimeType = mime, sizeBytes = next.length(), file = next.name, image = true, origin = origin)
        }
        next.delete()
        if (edge < 500) throw AttachException(Language.resources.getString(R.string.composer_is_too_large, name))
        edge = edge * 2 / 3
    } }
    @Suppress("UNREACHABLE_CODE") error("unreachable")
}

/**
 * Puts files another app shared into [draft], under the same limits as files picked here. Nothing is
 * sent. Returns what was left out, in words for the user, or null when everything fit.
 */
suspend fun importShared(graph: Graph, draft: Draft, environmentId: String?, uris: List<Uri>): String? {
    if (uris.isEmpty()) return null
    val connection = environmentId?.let(graph.environments::find)
    val limit = connection.fileLimit()
    val resize = graph.prefs[DevicePrefs.resizeImages]
    withContext(Dispatchers.Main.immediate) { draft.importing++ }
    try {
        val results = coroutineScope { uris.take(MaxAttachments).map { uri -> async { runCatching { importUri(graph.context, graph.drafts.files, uri, resize, limit) } } }.awaitAll() }
        val left = uris.size - uris.take(MaxAttachments).size + withContext(Dispatchers.Main.immediate) { draft.attach(results.mapNotNull { it.getOrNull() }) }
        val failures = results.mapNotNull { it.exceptionOrNull() }
        failures.firstOrNull { it is kotlinx.coroutines.CancellationException }?.let { throw it }
        return listOfNotNull(
            if (left > 0) Language.resources.getQuantityString(R.plurals.composer_attachments_did_not_fit_a_message_holds, left, left, MaxAttachments) else null,
            when (failures.size) {
                0 -> null
                1 -> failures.single().message ?: Language.resources.getString(R.string.composer_one_file_could_not_be_added)
                else -> Language.resources.getQuantityString(R.plurals.composer_files_could_not_be_added, failures.size, failures.size, failures.first().message.orEmpty())
            },
        ).joinToString(" ").ifEmpty { null }
    } finally {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main.immediate) { draft.importing-- }
    }
}

/** Everything that puts files into one draft, on behalf of one machine. */
internal class Attacher(val graph: Graph, private val draft: Draft, private val environmentId: () -> String?, private val say: (String) -> Unit) {
    private val connection get() = environmentId()?.let(graph.environments::find)
    private val files get() = graph.drafts.files

    fun addUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        run {
            val limit = connection.fileLimit()
            val resize = graph.prefs[DevicePrefs.resizeImages]
            coroutineScope { uris.take(MaxAttachments).map { uri -> async { runCatching { importUri(graph.context, files, uri, resize, limit) } } }.awaitAll() }
        }
    }

    /** Keep the original in place until the replacement was copied and validated. */
    fun replace(id: String, uri: Uri) {
        val old = draft.liveFiles().firstOrNull { it.id == id } ?: return
        val target = environmentId() ?: return
        val resize = graph.prefs[DevicePrefs.resizeImages]
        val limit = connection.fileLimit()
        draft.importing++
        graph.scope.launch(Dispatchers.Main) {
            try {
                val next = importUri(graph.context, files, uri, resize, limit)
                if (environmentId() != target || !draft.replaceFile(id, next)) {
                    withContext(Dispatchers.IO) { files.of(next).delete() }
                    say(Language.resources.getString(R.string.composer_that_file_could_not_be_added))
                    return@launch
                }
                graph.uploads.drop(target, old)
                upload(target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                say(error.message ?: Language.resources.getString(R.string.composer_that_file_could_not_be_added))
            } finally {
                draft.importing--
            }
        }
    }

    suspend fun addRecording(copy: File, name: String) {
        val audio = finish(files, copy, name, "audio/wav", null, false, connection.fileLimit())
        if (draft.attach(listOf(audio)) != 0) {
            throw AttachException(Language.resources.getQuantityString(
                R.plurals.composer_attachments_did_not_fit_a_message_holds, 1, 1, MaxAttachments,
            ))
        }
        environmentId()?.let { upload(it) }
    }

    fun addCopy(copy: File, name: String, type: String) = run {
        listOf(runCatching { finish(files, copy, name, type, null, graph.prefs[DevicePrefs.resizeImages], connection.fileLimit()) }.onFailure { copy.delete() })
    }

    /** True when the text became a file, because it is too long to read in a message. */
    fun addText(text: String, room: Int): Boolean {
        val tooLong = text.length > room
        if (!tooLong && !isLargePaste(text)) return false
        if (connection.fileLimit() == null) {
            if (tooLong) say(Language.resources.getString(R.string.composer_that_text_is_too_long_for_this))
            return tooLong
        }
        run(instead = {
            // The paste counts as handled, so without a file its words go where they would have gone.
            (draft.string.length + text.length <= MessageMaxChars).also { if (it) draft.insert(text, spaced = false) }
        }) {
            val name = pastedTextName(draft.files.map { it.name })
            val copy = files.create("txt")
            try {
                copy.writeText(text)
                listOf(Result.success(DraftFile(name = name, mimeType = "text/plain", sizeBytes = copy.length(), file = copy.name, pasted = true)))
            } catch (_: IOException) {
                copy.delete()
                listOf(Result.failure(AttachException(Language.resources.getString(R.string.composer_that_file_could_not_be_added))))
            }
        }
        return true
    }

    /** Brings files of a pasted message over from the machine that holds them. */
    suspend fun copyFrom(sourceEnvironment: String, attachmentId: String, name: String, type: String, image: Boolean): DraftFile = withContext(Dispatchers.IO) {
        val copy = files.create(name.substringAfterLast('.', "").filter(Char::isLetterOrDigit).take(8))
        val limit = connection.fileLimit() ?: UploadLimit(MaxImageBytes)
        val source = graph.environments.find(sourceEnvironment)
        val owner = source?.chatAccess?.value
        fun readable() = source == null || owner != null && source.chatAccess.value === owner
        try {
            if (!readable()) throw IOException(ConnectWords.current.requestGone())
            val local = graph.drafts.findFile(sourceEnvironment, attachmentId)?.let(files::of)?.takeIf(File::isFile)
            if (local != null) {
                local.inputStream().use { copyToDraft(it, copy, name, local.length(), limit) }
            } else {
                val url = graph.assets.url(AssetRef.attachment(sourceEnvironment, attachmentId)).url
                graph.environments.http.newCall(Request.Builder().url(url).build()).readResponse { response ->
                    if (!response.isSuccessful) throw IOException(statusError(response.code))
                    copyToDraft(response.body.byteStream(), copy, name, response.body.contentLength(), limit)
                }
            }
            if (!readable()) throw IOException(ConnectWords.current.requestGone())
            DraftFile(name = name, mimeType = type, sizeBytes = copy.length(), file = copy.name, image = image)
        } catch (error: Exception) {
            copy.delete()
            throw error
        }
    }

    /** [instead] can take in what did not become a file. True when it did, and then nothing is said. */
    private fun run(instead: () -> Boolean = { false }, load: suspend () -> List<Result<DraftFile>>) {
        val text = draft.string
        draft.importing++
        graph.scope.launch(Dispatchers.Main) {
            try {
                val results = withContext(Dispatchers.IO) { load() }
                val ready = results.mapNotNull { it.getOrNull() }
                // The message left while the files were still on their way in.
                if (draft.blank && text.isNotBlank()) {
                    ready.forEach { files.of(it).delete() }
                    return@launch
                }
                val left = draft.attach(ready)
                environmentId()?.let { target -> upload(target) }
                val failure = results.firstNotNullOfOrNull { it.exceptionOrNull() }
                if (left > 0) say(Language.resources.getQuantityString(R.plurals.composer_attachments_did_not_fit_a_message_holds, left, left, MaxAttachments))
                else if (failure != null && !instead()) say(failure.message ?: Language.resources.getString(R.string.composer_that_file_could_not_be_added))
            } finally {
                draft.importing--
            }
        }
    }

    /** Starts what has not been sent to [target] yet, and remembers where it went. */
    fun upload(target: String) = draft.liveFiles().forEach { file ->
        if (graph.uploads.states.value[graph.uploads.keyOf(target, file)] !is Upload.Failed) start(target, file)
    }

    fun retry(file: DraftFile) {
        val target = environmentId() ?: return
        val failed = graph.uploads.states.value[graph.uploads.keyOf(target, file)] as? Upload.Failed ?: return
        if (!failed.replace && draft.liveFiles().any { it.id == file.id }) start(target, file)
    }

    private fun start(target: String, file: DraftFile) {
        if (file.uploadedTo == target && file.uploadedId != null) return
        // Where everything else changes a draft. Elsewhere a file attached at the same moment could get lost.
        graph.uploads.start(target, file) { id ->
            graph.scope.launch(Dispatchers.Main) {
                // A checkout can move to another machine while an older upload finishes.
                if (draft.place?.environmentId?.let { it != target } == true) return@launch
                draft.update(file.id) { it.copy(uploadedId = id, uploadedTo = target) }
            }
        }
    }

    fun remove(file: DraftFile) {
        draft.detach(file.id)
        environmentId()?.let { graph.uploads.drop(it, file) }
    }
}
