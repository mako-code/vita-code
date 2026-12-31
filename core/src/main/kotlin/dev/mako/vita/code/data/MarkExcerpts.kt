package dev.mako.vita.code.data

import android.util.AtomicFile
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import okio.ByteString.Companion.encodeUtf8

/** A short excerpt and where it came from. A chat can fall out of the computer's list long before its bookmark is removed. */
@Serializable
data class MarkWords(
    val words: String,
    val turn: String? = null,
    val asked: String? = null,
    val title: String? = null,
    val projectId: String? = null,
    val projectTitle: String? = null,
    val markedAt: Long = 0,
    /** Supplied by a loaded chat. Only the short excerpt above ever goes into preferences. */
    @Transient val fullText: String? = null,
    /** Older bookmarks recorded a question beside replies, but not beside the question itself. */
    val reply: Boolean = asked != null,
)

/** Reuse the keys already on the phone. Either identifier may itself contain colons. */
fun bookmarkIds(computer: String, thread: String) = pref("marks:${computer.length}:$computer:$thread", emptyList<String>())
fun bookmarkKey(thread: String, message: String) = "${thread.length}:$thread:$message"

fun bookmarkParts(key: String): Pair<String, String>? {
    val start = key.indexOf(':') + 1
    if (start == 0) return null
    val size = key.substring(0, start - 1).toIntOrNull() ?: return null
    if (size !in 1..(key.length - start - 2) || key[start + size] != ':') return null
    val thread = key.substring(start, start + size)
    val message = key.substring(start + size + 1)
    return if (bookmarkKey(thread, message) == key) thread to message else null
}

/** One pairing with a computer. The same computer paired anew is another one. */
val SavedEnvironment.pairing: String get() = "$id/$mediaKey"

/**
 * The excerpts of marked messages, by the pairing they were read through and then by chat and message. They are words
 * of a conversation, so they go with their pairing. [paired] says whether one still stands.
 */
class MarkExcerpts(
    private val prefs: Prefs,
    private val directory: File,
    private val scope: CoroutineScope,
    private val paired: (String) -> Boolean,
) {
    // Keep message text apart from the bounded chat cache. Serialize disk operations in the
    // order of the edits, so a pending write cannot undo a removal or race another save.
    private val io = Dispatchers.IO.limitedParallelism(1)
    private fun file(pairing: String, key: String) = File(directory, bookmarkKey(pairing, key).encodeUtf8().sha256().hex())

    private fun save(connection: EnvironmentConnection, thread: String, key: String, words: MarkWords) {
        val text = words.fullText?.takeIf { it.isNotBlank() } ?: return
        val pairing = connection.saved.pairing
        val read = ThreadRead(connection, thread)
        val access = connection.chatAccess.value ?: return
        scope.launch(io) {
            if (!read.current() || access !== connection.chatAccess.value || !connection.scopes.value.canReadChats() || !paired(pairing)) return@launch
            val target = file(pairing, key)
            if (text == words.words) target.delete()
            else if (target.readTextOrNull() != text) AtomicFile(target).keep(text.toByteArray())
        }
    }

    private fun File.readTextOrNull() = try { if (isFile) readText() else null } catch (_: IOException) { null }

    /** Null for old marks and where the excerpt itself already holds the whole message. */
    suspend fun read(connection: EnvironmentConnection, thread: String, message: String): String? = withContext(io) {
        val pairing = connection.saved.pairing
        val read = ThreadRead(connection, thread)
        val access = connection.chatAccess.value ?: return@withContext null
        fun allowed() = read.current() && access === connection.chatAccess.value && connection.scopes.value.canReadChats() && paired(pairing)
        if (!allowed()) return@withContext null
        file(pairing, bookmarkKey(thread, message)).readTextOrNull()?.takeIf { allowed() }
    }

    /** The chat and the list on Home always add and remove the same message. */
    @Synchronized
    fun set(connection: EnvironmentConnection, thread: String, message: String, words: MarkWords?) {
        val computer = connection.saved
        if (!connection.mayKeep(thread) || !paired(computer.pairing)) return
        if (words != null && (connection.chatAccess.value == null || !connection.scopes.value.canReadChats())) return
        val ids = bookmarkIds(computer.id, thread)
        val others = prefs[ids] - message
        prefs[ids] = if (words == null) others else listOf(message) + others
        val key = bookmarkKey(thread, message)
        if (words != null) save(connection, thread, key, words)
        keep(computer.pairing, mapOf(key to words), reads = true)
    }

    /** Fill in old excerpts as a chat loads, without bringing back a bookmark since removed on Home. */
    @Synchronized
    fun refresh(connection: EnvironmentConnection, thread: String, words: Map<String, MarkWords>) {
        val computer = connection.saved
        if (words.isEmpty() || !connection.mayKeep(thread) || connection.chatAccess.value == null || !connection.scopes.value.canReadChats() || !paired(computer.pairing)) return
        val ids = prefs[bookmarkIds(computer.id, thread)].toSet()
        val before = prefs[All][computer.pairing].orEmpty()
        val changed = words.filterKeys { it in ids }.mapKeys { bookmarkKey(thread, it.key) }.mapValues { (key, value) ->
            val old = before[key]
            value.copy(
                markedAt = old?.markedAt ?: 0,
                title = value.title ?: old?.title,
                projectId = value.projectId ?: old?.projectId,
                projectTitle = value.projectTitle ?: old?.projectTitle?.takeIf { old.projectId == value.projectId || value.projectId == null },
            )
        }
        for ((key, value) in changed) save(connection, thread, key, value)
        keep(computer.pairing, changed, reads = true)
    }

    /** Takes over [changed], where null forgets one. Nothing new is kept without the right to read chats ([reads]), or for a pairing that is gone. */
    @Synchronized
    fun keep(pairing: String, changed: Map<String, MarkWords?>, reads: Boolean) {
        val before = prefs[All]
        val own = LinkedHashMap(before[pairing].orEmpty())
        // An open chat can still tell of its marks after its computer was removed.
        val adds = reads && paired(pairing)
        for ((key, words) in changed) {
            if (words == null) {
                own.remove(key)
                scope.launch(io) { file(pairing, key).delete() }
            } else if (adds) own[key] = words.copy(fullText = null)
        }
        val next = if (own.isEmpty()) before - pairing else before + (pairing to own)
        if (next != before) prefs[All] = next
    }

    /** For a computer that was removed. */
    fun forget(environmentId: String) = drop { it.substringBeforeLast('/') == environmentId }

    /** Deletion is explicit. Absence from the list can just mean archived, older or offline. */
    @Synchronized
    fun forgetThread(environmentId: String, threadId: String) {
        val ids = bookmarkIds(environmentId, threadId)
        if (prefs[ids].isNotEmpty()) prefs[ids] = emptyList()
        val prefix = bookmarkKey(threadId, "")
        for ((pairing, words) in prefs[All]) if (pairing.substringBeforeLast('/') == environmentId) {
            val gone = words.keys.filter { it.startsWith(prefix) }
            if (gone.isNotEmpty()) keep(pairing, gone.associateWith { null }, reads = false)
        }
    }

    /** Only what was read through one of the [living] pairings. Ask for this only when all saved computers are known. */
    @Synchronized
    fun retain(living: Set<String>) {
        drop { it !in living }
        // Also remove any file left between a disk write and saving preferences at shutdown.
        val all = prefs[All]
        scope.launch(io) {
            val files = directory.listFiles() ?: return@launch
            val kept = all.flatMapTo(HashSet()) { (pairing, entries) -> entries.keys.map { file(pairing, it) } }
            for (file in files) if (file !in kept) file.delete()
        }
    }

    @Synchronized
    private fun drop(gone: (String) -> Boolean) {
        val before = prefs[All]
        val removed = before.filterKeys(gone)
        if (removed.isEmpty()) return
        val after = before - removed.keys
        // Per-chat lists predate pairing keys. Do not rediscover an old mark when a new
        // pairing happens to have a conversation and message with the same identifiers.
        for ((pairing, entries) in removed) {
            scope.launch(io) { for (key in entries.keys) file(pairing, key).delete() }
            val id = pairing.substringBeforeLast('/')
            val retained = after.filterKeys { it.substringBeforeLast('/') == id }.values
            val old = entries.keys.filter { key -> retained.none { key in it } }.mapNotNull(::bookmarkParts)
            for ((thread, messages) in old.groupBy({ it.first }, { it.second })) {
                val ids = bookmarkIds(id, thread)
                val saved = prefs[ids]
                if (saved.isNotEmpty()) prefs[ids] = saved - messages.toSet()
            }
        }
        prefs[All] = after
    }

    companion object {
        val All = pref("markWords", emptyMap<String, Map<String, MarkWords>>())
    }
}
