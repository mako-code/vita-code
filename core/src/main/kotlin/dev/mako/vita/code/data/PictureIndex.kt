package dev.mako.vita.code.data

import android.content.Context
import android.util.AtomicFile
import dev.mako.vita.protocol.SeenPicture
import dev.mako.vita.protocol.isTiny
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.encodeUtf8

private const val MostThreads = 400
private const val LostForMs = 24 * 60 * 60_000L

/** What this phone knows of the pictures of one thread. */
@Serializable
data class KnownPictures(
    val threadId: String,
    /** The thread whose agent sent this one off. Its pictures are shown there. */
    val parent: String? = null,
    /** The saved copy of the thread this was read from, by the time it was written. */
    val copyOf: Long = 0,
    /** The newest thing that had been said or done, by the computer's clock. */
    val upTo: Long = 0,
    /** Oldest first. */
    val pictures: List<SeenPicture> = emptyList(),
    /** When the computer said that it no longer has one, by the picture's id. */
    val lost: Map<String, Long> = emptyMap(),
) {
    /** Known to be gone, for a day. Files come back, so after that the computer is asked again. */
    fun isLost(id: String, now: Long = System.currentTimeMillis()): Boolean = lost[id]?.let { now - it in 0 until LostForMs } == true

    /** Without what turned out to be none, or too small to look at. What has a size is no guess: earlier versions saved it as one. */
    val shown: List<SeenPicture> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        pictures.map { if (it.guess && it.size != null) it.copy(guess = false) else it }.filter { !it.guess && it.size?.isTiny() != true }
    }
}

/** One index per set of paired computers. Deletions can arrive while the gallery is closed. */
class PictureIndex internal constructor(private val context: Context, private val examples: Boolean) {
    private val json = Json { ignoreUnknownKeys = true }
    private val writing = Mutex()
    private val opened = HashSet<String>()
    private val _known = MutableStateFlow<Map<ThreadKey, KnownPictures>?>(null)
    val known = _known.asStateFlow()

    private fun file(key: ThreadKey): File {
        val id = key.threadId
        val name = if (id.length in 1..120 && id.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' })
            id else "~" + id.encodeUtf8().sha256().hex()
        return File(PictureFiles.known(context, key.environmentId), "$name.json")
    }

    private fun legacy(key: ThreadKey): File {
        val name = key.threadId.takeLast(120).map { if (it.isLetterOrDigit() || it == '-') it else '_' }.joinToString("")
        return File(PictureFiles.known(context, key.environmentId), "$name.json")
    }

    private fun read(file: File): KnownPictures? = runCatching {
        json.decodeFromString(KnownPictures.serializer(), file.readText())
    }.getOrNull()

    // A preview can finish after the computer reported the original missing. On restart
    // don't suppress that local copy for another day, even for an index from an older app.
    private fun KnownPictures.restored(key: ThreadKey): KnownPictures {
        if (lost.isEmpty()) return this
        val missing = lost.filterKeys { id -> isLost(id) && !PictureFiles.hasHeader(PictureFiles.copy(context, key, id)) }
        return if (missing.size == lost.size) this else copy(lost = missing)
    }

    private fun load(key: ThreadKey): KnownPictures? {
        val target = file(key)
        if (target.exists()) return read(target)?.takeIf { it.threadId == key.threadId }
        val old = legacy(key)
        if (old == target || !old.exists()) return null
        // Previous file names collapsed different ids into one. The id inside always wins.
        val found = read(old)?.takeIf { it.threadId == key.threadId } ?: return null
        old.renameTo(target)
        return found
    }

    suspend fun open(connections: List<EnvironmentConnection>) = withContext(Dispatchers.IO) {
        writing.withLock {
            val foundByKey = HashMap<ThreadKey, KnownPictures>()
            for (connection in connections) {
                if (connection.forgotten || !opened.add(connection.id)) continue
                val files = PictureFiles.known(context, connection.id).listFiles().orEmpty().filter { it.extension == "json" }
                val entries = if (files.size <= MostThreads) files else files.sortedByDescending { it.lastModified() }.also {
                    it.drop(MostThreads).forEach(File::delete)
                }.take(MostThreads)
                for (entry in entries) {
                    val found = read(entry) ?: continue
                    if (!connection.mayKeep(found.threadId)) continue
                    val key = ThreadKey(connection.id, found.threadId)
                    val target = file(key)
                    if (entry != target) {
                        if (entry != legacy(key) || target.exists()) continue
                        entry.renameTo(target)
                    }
                    foundByKey[key] = found.restored(key)
                }
            }
            if (_known.value == null || foundByKey.isNotEmpty()) _known.value = foundByKey + _known.value.orEmpty()
        }
    }

    suspend fun recall(key: ThreadKey) {
        if (_known.value?.get(key) != null) return
        withContext(Dispatchers.IO) {
            writing.withLock {
                if (_known.value?.get(key) == null) load(key)?.restored(key)?.let { _known.value = _known.value.orEmpty() + (key to it) }
            }
        }
    }

    /** Serialize the last check, update and write with removal. Streaming text alone needs no disk write. */
    suspend fun update(key: ThreadKey, streaming: Boolean = false, change: (KnownPictures?) -> KnownPictures?) = writing.withLock {
        val before = _known.value?.get(key)
        val next = change(before) ?: return@withLock
        if (next == before) return@withLock
        _known.value = _known.value.orEmpty() + (key to next)
        if (examples || streaming && before?.pictures == next.pictures) return@withLock
        withContext(Dispatchers.IO) {
            val target = AtomicFile(file(key).also { it.parentFile?.mkdirs() })
            val stream = runCatching { target.startWrite() }.getOrNull() ?: return@withContext
            try {
                stream.write(json.encodeToString(KnownPictures.serializer(), next).toByteArray())
                target.finishWrite(stream)
            } catch (_: Exception) {
                target.failWrite(stream)
            }
        }
    }

    /** Reuse an older thumbnail offline. Older releases already included the entry and source in its name. */
    suspend fun hasCopy(read: ThreadRead, target: File): Boolean = writing.withLock {
        if (!read.current()) return@withLock false
        if (target.isFile) return@withLock true
        val old = File(PictureFiles.copies(context, read.connection.id), target.name)
        if (!old.isFile) return@withLock false
        target.parentFile?.mkdirs()
        old.renameTo(target)
    }

    /** Takes away a copy that could not be read, so that it is made anew. False when there was none. */
    suspend fun dropCopy(read: ThreadRead, target: File): Boolean = withContext(Dispatchers.IO) {
        writing.withLock { read.current() && target.isFile && target.delete() }
    }

    /** The thumbnail can have been requested before an unpair or deletion. */
    suspend fun finishCopy(read: ThreadRead, temporary: File, target: File): Boolean =
        writing.withLock { read.current() && temporary.renameTo(target) }

    internal suspend fun forget(key: ThreadKey) = withContext(Dispatchers.IO) {
        writing.withLock {
            val seen = _known.value?.get(key)
            if (seen != null) _known.value = _known.value.orEmpty() - key
            if (examples) return@withLock
            val stored = load(key)
            val target = file(key)
            AtomicFile(target).delete()
            val old = legacy(key)
            if (old != target && old.exists() && read(old)?.threadId == key.threadId) AtomicFile(old).delete()
            PictureFiles.forget(context, key, seen?.pictures.orEmpty() + stored?.pictures.orEmpty())
        }
    }

    internal suspend fun forget(environmentId: String) = writing.withLock {
        opened.remove(environmentId)
        _known.value = _known.value?.filterKeys { it.environmentId != environmentId }
        if (!examples) PictureFiles.forget(context, environmentId)
    }
}
