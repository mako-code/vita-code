package dev.mako.vita.code.data

import dev.mako.vita.protocol.ComposerWords
import dev.mako.vita.protocol.ConnectWords
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.await
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source

sealed interface Upload {
    /** From 0 to 1. */
    data class Running(val progress: Float) : Upload
    data class Done(val attachmentId: String) : Upload
    data class Failed(val reason: String, val status: Int?, val missing: Boolean) : Upload {
        // A missing file or a rejected payload needs different data. An expired session or a
        // temporarily unavailable computer can recover with the same file.
        val replace: Boolean get() = missing || when (status) {
            400, 413, 415, 422 -> true
            else -> false
        }
    }
}

/** The server or the file itself makes this upload pointless to repeat. */
class UploadRefusedException(message: String, val note: DraftNote = DraftNote(DraftNote.Kind.Said, message)) : Exception(message) {
    constructor(kind: DraftNote.Kind, detail: String = "", code: Int = 0) : this(DraftNote(kind, detail, code))
    private constructor(note: DraftNote) : this(note.text, note)
}

/**
 * Sends files the moment they are attached, three at a time to each machine. The message that needs
 * one later joins the transfer already under way instead of starting its own.
 */
class Uploads internal constructor(
    private val find: (String) -> EnvironmentConnection?,
    private val http: OkHttpClient,
    private val files: AttachmentFiles,
    private val scope: CoroutineScope,
) {
    constructor(environments: Environments, files: AttachmentFiles, scope: CoroutineScope) : this(environments::find, environments.http, files, scope)

    private val _states = MutableStateFlow<Map<String, Upload>>(emptyMap())

    /** By [keyOf]. */
    val states: StateFlow<Map<String, Upload>> = _states.asStateFlow()
    private val jobs = HashMap<String, Deferred<String>>()
    val idle: Boolean get() = synchronized(jobs) { jobs.values.all { it.isCompleted } }
    private val slots = HashMap<String, Semaphore>()

    fun keyOf(environmentId: String, file: DraftFile) = "$environmentId/${file.id}"

    /** Starts early, without anyone waiting. A failure only shows on the file. */
    fun start(environmentId: String, file: DraftFile, onDone: (String) -> Unit = {}) {
        scope.launch {
            try {
                onDone(upload(environmentId, file))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // The state carries the reason.
            }
        }
    }

    suspend fun upload(environmentId: String, file: DraftFile): String {
        val key = keyOf(environmentId, file)
        val before = synchronized(jobs) { jobs[key] }
        val earlier = (_states.value[key] as? Upload.Done)?.attachmentId
        if (before?.isCompleted == true && earlier != null) {
            // Machines throw away uploads that waited too long for their message.
            val connection = find(environmentId) ?: throw UploadRefusedException(DraftNote.Kind.MachineGone)
            if (stillThere(connection, earlier)) return earlier
            synchronized(jobs) { if (jobs[key] === before) jobs.remove(key) }
        }
        val job = synchronized(jobs) {
            jobs[key]?.takeIf { !it.isCancelled && !(it.isCompleted && _states.value[key] is Upload.Failed) } ?: scope.async(Dispatchers.IO) {
                try {
                    val slot = synchronized(slots) { slots.getOrPut(environmentId) { Semaphore(3) } }
                    val id = slot.withPermit { transfer(environmentId, file, key) }
                    _states.update { it + (key to Upload.Done(id)) }
                    id
                } catch (error: CancellationException) {
                    _states.update { it - key }
                    throw error
                } catch (error: Exception) {
                    val note = (error as? UploadRefusedException)?.note
                    val status = if (note?.kind == DraftNote.Kind.UploadNotAccepted) note.code else (error as? HttpStatusException)?.status
                    val failure = Upload.Failed(error.message ?: ComposerWords.current.uploadFailed(), status, note?.kind == DraftNote.Kind.FileGone)
                    _states.update { it + (key to failure) }
                    throw error
                }
            }.also { jobs[key] = it }
        }
        return job.await()
    }

    /** Forgets a file that was taken out, on this phone and on the machine. */
    fun drop(environmentId: String, file: DraftFile) {
        val key = keyOf(environmentId, file)
        val done = (_states.value[key] as? Upload.Done)?.attachmentId ?: file.uploadedId?.takeIf { file.uploadedTo == environmentId }
        synchronized(jobs) { jobs.remove(key) }?.cancel()
        _states.update { it - key }
        if (done != null) scope.launch { delete(environmentId, done) }
    }

    /** Lets go of a delivered message's files, whose uploads now belong to the thread. */
    fun release(environmentId: String, sent: List<DraftFile>) {
        val keys = sent.map { keyOf(environmentId, it) }
        synchronized(jobs) { keys.forEach(jobs::remove) }
        _states.update { it - keys.toSet() }
    }

    private suspend fun delete(environmentId: String, id: String) {
        val connection = find(environmentId) ?: return
        repeat(2) {
            val gone = runCatching { connection.call("attachments.delete", buildJsonObject { put("attachmentId", id) }) }
            if (gone.isSuccess || (gone.exceptionOrNull() as? RpcException)?.errorTag == "AssetAttachmentNotFoundError") return
        }
    }

    private suspend fun transfer(environmentId: String, file: DraftFile, key: String): String {
        val connection = find(environmentId) ?: throw UploadRefusedException(DraftNote.Kind.MachineGone)
        if (file.uploadedId != null && file.uploadedTo == environmentId && stillThere(connection, file.uploadedId)) return file.uploadedId
        val source = files.of(file)
        if (!source.exists()) throw UploadRefusedException(DraftNote.Kind.FileGone, file.name)
        _states.update { it + (key to Upload.Running(0f)) }
        if (source.length() > UsualFileBytes && !connection.awaitDirect(DirectWaitMs)) {
            // Not refused for good: the next try finds a direct route when the phone is back in reach of one.
            val size = sizeText(source.length())
            val (usual, most) = sizeText(UsualFileBytes) to sizeText(DirectFileBytes)
            throw IOException(
                if (connection.route.value?.isRelay == true) ConnectWords.current.fileNeedsDirect(file.name, size, usual, most)
                else ConnectWords.current.fileNeedsDirectHere(file.name, size, usual, most),
            )
        }
        val target = connection.call("attachments.createUploadUrl", buildJsonObject {
            put("type", if (file.image) "image" else "file")
            put("name", file.name)
            put("mimeType", file.mimeType)
            put("sizeBytes", source.length())
        }).obj()
        val id = target?.get("attachmentId").str() ?: throw IOException(ComposerWords.current.uploadNotOffered(connection.saved.label))
        val path = target?.get("relativeUrl").str() ?: throw IOException(ComposerWords.current.uploadNotOffered(connection.saved.label))
        try {
            val url = connection.baseUrl.toHttpUrl().resolve(path) ?: throw IOException(ComposerWords.current.uploadNotOffered(connection.saved.label))
            var shown = 0
            val body = FileBody(source, file.mimeType) { sent ->
                val percent = (sent * 100 / source.length().coerceAtLeast(1)).toInt()
                if (percent > shown) {
                    shown = percent
                    _states.update { it + (key to Upload.Running(percent / 100f)) }
                }
            }
            http.newCall(Request.Builder().url(url).post(body).build()).await().use { response ->
                if (response.isSuccessful) return id
                if (response.code !in retryable) throw UploadRefusedException(DraftNote.Kind.UploadNotAccepted, file.name, response.code)
                throw HttpStatusException(response.code, null, ComposerWords.current.uploadNotFinished(file.name, response.code), null)
            }
        } catch (error: Throwable) {
            scope.launch { delete(environmentId, id) }
            throw error
        }
    }

    private suspend fun stillThere(connection: EnvironmentConnection, id: String): Boolean = try {
        connection.call("assets.createUrl", buildJsonObject { put("resource", AssetRef.attachment(connection.id, id).resource) })
        true
    } catch (error: RpcException) {
        if (error.errorTag != "AssetAttachmentNotFoundError") throw error
        false
    }

    private class FileBody(private val file: File, private val type: String, private val onSent: (Long) -> Unit) : RequestBody() {
        override fun contentType(): MediaType? = type.toMediaTypeOrNull()
        override fun contentLength() = file.length()
        override fun writeTo(sink: BufferedSink) = file.source().use { source ->
            var sent = 0L
            while (true) {
                val read = source.read(sink.buffer, 64 * 1024L)
                if (read == -1L) break
                sent += read
                sink.emitCompleteSegments()
                onSent(sent)
            }
        }
    }

    companion object {
        private const val DirectWaitMs = 8_000L
        /** The numbers from 520 on are said by the tunnel in between, while the computer behind it is silent. */
        private val retryable = setOf(408, 429, 500, 502, 503, 504) + (520..524) + 530

        fun wire(file: DraftFile, id: String): JsonObject = buildJsonObject {
            put("type", if (file.image) "image" else "file")
            put("id", id)
            put("name", file.name)
            put("mimeType", file.mimeType)
            put("sizeBytes", file.sizeBytes)
            if (file.pasted) put("source", buildJsonObject { put("_tag", "pasted-text") })
        }
    }
}
