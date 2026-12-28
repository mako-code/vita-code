package dev.mako.vita.code.data

import android.content.Context
import android.util.AtomicFile
import android.util.LruCache
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.forNextTime
import dev.mako.vita.protocol.saveTo
import dev.mako.vita.protocol.savedThread
import dev.mako.vita.protocol.str
import java.io.File
import java.util.WeakHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.encodeUtf8

/** The last known state of conversations that were open, so they are there at once and offline. */
class ThreadCache(context: Context) {
    // Android empties the cache folder when space runs low, and offline reading has to survive that.
    private val directory = File(context.filesDir, "threads").also { kept ->
        val before = File(context.cacheDir, "threads")
        if (!kept.exists() && before.exists()) before.renameTo(kept)
        kept.mkdirs()
    }

    private val shells = ShellCache.folder(context)
    private val prefixes = object : LruCache<String, String>(16) {
        override fun create(key: String) = "v2-" + key.encodeUtf8().sha256().hex() + "-"
    }

    private fun read(file: File): ThreadState? = runCatching {
        file.inputStream().use(::savedThread).copy(live = false).forNextTime()
    }.getOrNull()

    suspend fun load(environmentId: String, threadId: String): ThreadState? = withContext(Dispatchers.IO) {
        val target = file(environmentId, threadId).baseFile
        if (target.exists()) return@withContext read(target)
        val old = legacy(environmentId, threadId)
        if (!old.isFile) return@withContext null
        // Old filenames lost part of the chat id and used a short computer hash. Only migrate
        // when a single saved computer and the id inside the file both agree.
        writing.withLock {
            if (target.exists()) return@withLock read(target)
            if (!ownsLegacy(environmentId)) return@withLock null
            val copy = read(old) ?: return@withLock null
            if (copy.thread["id"].str() != threadId) return@withLock null
            old.renameTo(target)
            copy
        }
    }

    /**
     * One file at a time. Two screens can have the same conversation open, and the unfinished copy that
     * an atomic write renames at its end has one name for all who write that file.
     */
    private val writing = Mutex()

    internal suspend fun save(read: ThreadRead, state: ThreadState) =
        save(read.connection.id, read.threadId, state, read::current)

    /** Keep a recently opened chat near the front of the offline archive without
     * encoding the whole conversation again. A missing copy needs a real save. */
    internal suspend fun retain(read: ThreadRead): Boolean = writing.withLock { withContext(Dispatchers.IO) {
        if (!read.current()) return@withContext false
        val saved = file(read.connection.id, read.threadId).baseFile
        saved.isFile && saved.setLastModified(System.currentTimeMillis())
    } }

    suspend fun save(environmentId: String, threadId: String, state: ThreadState) {
        save(environmentId, threadId, state) { true }
    }

    private suspend fun save(environmentId: String, threadId: String, state: ThreadState, current: () -> Boolean): Boolean = writing.withLock { withContext(Dispatchers.IO) {
        if (environmentId == ExampleWorld.Id || !current()) return@withContext false
        val target = file(environmentId, threadId)
        // A phone without space keeps no copy, and goes on without.
        val stream = runCatching { target.startWrite() }.getOrNull() ?: return@withContext false
        try {
            state.forNextTime().saveTo(stream)
            if (!target.finishChecked(stream)) return@withContext false
        } catch (error: Exception) {
            target.failWrite(stream)
            return@withContext false
        }
        prune()
        true
    } }

    private val open = HashMap<Pair<String, String>, Int>()

    /** Whoever has a conversation open saves it, so nothing else may. */
    internal fun opened(environmentId: String, threadId: String) = synchronized(open) { open.merge(environmentId to threadId, 1, Int::plus) }
    internal fun closed(environmentId: String, threadId: String) = synchronized(open) { open.computeIfPresent(environmentId to threadId) { _, count -> (count - 1).takeIf { it > 0 } } }
    fun isOpen(environmentId: String, threadId: String): Boolean = synchronized(open) { (environmentId to threadId) in open }

    /** When a conversation was saved last, or 0. */
    fun savedAt(environmentId: String, threadId: String): Long = file(environmentId, threadId).baseFile.lastModified()

    /** Look at the bounded offline folder once. A computer can have thousands of unsaved chats. */
    suspend fun savedAmong(environmentId: String, threadIds: Set<String>): Map<String, Long> = withContext(Dispatchers.IO) {
        if (threadIds.isEmpty()) return@withContext emptyMap()
        val prefix = checkNotNull(prefixes.get(environmentId))
        val old = oldPrefix(environmentId)
        val times = HashMap<String, Long>()
        val encoded = HashMap<String, Long>()
        val oldTimes = HashMap<String, Long>()
        for (copy in directory.listFiles().orEmpty()) {
            val name = copy.name
            if ('.' in name) continue
            when {
                name.startsWith(prefix) -> {
                    val id = name.removePrefix(prefix)
                    if (id.startsWith('~')) encoded[id] = copy.lastModified()
                    else if (id in threadIds) times[id] = copy.lastModified()
                }
                name.startsWith(old) -> oldTimes[name] = copy.lastModified()
            }
        }
        // Only unusual names and the first visit after an upgrade need a lookup by chat id.
        // load() verifies ownership and the original id before reading or migrating a legacy file.
        val before = oldTimes.isNotEmpty() && ownsLegacy(environmentId)
        if (encoded.isNotEmpty() || before) for (id in threadIds) {
            if (id in times) continue
            val date = if (encoded.isNotEmpty() && !simple(id)) encoded[encodedId(id)] else null
            val saved = date ?: if (before) oldTimes[legacy(environmentId, id).name] else null
            if (saved != null) times[id] = saved
        }
        times
    }

    suspend fun delete(environmentId: String, threadId: String, current: () -> Boolean = { true }) = writing.withLock {
        withContext(Dispatchers.IO) {
            if (!current()) return@withContext
            file(environmentId, threadId).delete()
            val old = legacy(environmentId, threadId)
            if (old.isFile && ownsLegacy(environmentId) && read(old)?.thread?.get("id").str() == threadId) old.delete()
        }
    }

    /** Forgets every conversation of a machine that was removed. */
    suspend fun deleteAll(environmentId: String) = writing.withLock {
        withContext(Dispatchers.IO) {
            val prefix = checkNotNull(prefixes.get(environmentId))
            val old = oldPrefix(environmentId)
            directory.listFiles().orEmpty().forEach { file ->
                if (file.name.startsWith(prefix) || file.name.startsWith(old)) file.delete()
            }
        }
    }

    private fun prune() {
        val files = directory.listFiles() ?: return
        if (files.size <= MaxThreads) return
        // One filesystem lookup per file. Comparing repeatedly by lastModified used to read
        // the same timestamps hundreds of times at every save, even well below the limit.
        val over = files.size - MaxThreads
        val reading = synchronized(open) { open.keys.mapTo(HashSet()) { (host, id) -> file(host, id).baseFile.name } }
        val candidates = files.asSequence().filterNot { it.name in reading }
        if (over == 1) candidates.minByOrNull { it.lastModified() }?.delete()
        else candidates.map { it to it.lastModified() }.sortedBy { it.second }.take(over).forEach { it.first.delete() }
    }

    private fun plain(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '-'

    private fun simple(threadId: String) = threadId.length in 1..120 && threadId.all(::plain)
    private fun encodedId(threadId: String) = "~" + threadId.encodeUtf8().sha256().hex()

    private fun file(environmentId: String, threadId: String): AtomicFile {
        val id = if (simple(threadId)) threadId else encodedId(threadId)
        return AtomicFile(File(directory, checkNotNull(prefixes.get(environmentId)) + id))
    }

    private fun oldPrefix(id: String) = Integer.toHexString(id.hashCode()) + "-"

    private fun legacy(environmentId: String, threadId: String) =
        File(directory, oldPrefix(environmentId) + threadId.takeLast(120).map { if (plain(it)) it else '_' }.joinToString(""))

    private fun ownsLegacy(id: String) = shells.list().orEmpty().filter {
        it.endsWith(".json") && it.removeSuffix(".json").hashCode() == id.hashCode()
    }.singleOrNull() == "$id.json"

    companion object {
        private const val MaxThreads = 100
        // Share the write lock between all windows in this application, never across installations.
        private val caches = WeakHashMap<Context, ThreadCache>()
        fun of(context: Context): ThreadCache = synchronized(caches) {
            val app = context.applicationContext
            caches.getOrPut(app) { ThreadCache(app) }
        }
    }
}
