package dev.mako.vita.code.review.file

import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Spare
import dev.mako.vita.code.review.ask
import dev.mako.vita.protocol.review.ContentMatches
import dev.mako.vita.protocol.review.FileText
import dev.mako.vita.protocol.review.FolderEntry
import dev.mako.vita.protocol.review.FolderListing
import dev.mako.vita.protocol.review.TreeRow
import dev.mako.vita.protocol.review.foundRows
import dev.mako.vita.protocol.review.treeRows
import dev.mako.vita.protocol.take
import java.lang.ref.WeakReference
import java.util.LinkedHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class ContentOptions(val caseSensitive: Boolean = false, val wholeWord: Boolean = false, val useRegex: Boolean = false)

/** A null set of options means a name search. Spaces at either end count only in file contents. */
private data class FileSearch(val text: String, val options: ContentOptions?)

/** One folder of a machine as a tree. Folders are read when they are opened and remembered after that. */
@Stable
class FolderModel(val environmentId: String, val cwd: String) {
    private val listings = mutableStateMapOf<String, List<FolderEntry>>()
    private val reading = mutableStateListOf<String>()
    val errors = mutableStateMapOf<String, Throwable>()
    var open by mutableStateOf(setOf<String>())
        private set
    var selected by mutableStateOf<String?>(null)
    var cut by mutableStateOf(false)
        private set
    var refreshing by mutableStateOf(false)
        private set
    private val slots = Semaphore(4)

    var query by mutableStateOf("")
    var found by mutableStateOf<FolderListing?>(null)
        private set

    /** The words are looked for in the files and not in their names. */
    var inside by mutableStateOf(false)
    var hits by mutableStateOf<ContentMatches?>(null)
        private set
    internal var options by mutableStateOf(ContentOptions())
    private val request get() = if (inside) FileSearch(query, options) else FileSearch(query.trim(), null)
    private var hitsFor by mutableStateOf<FileSearch?>(null)
    val hitsAnswered: Boolean get() = hits != null && hitsFor == request
    internal val tooLong get() = inside && query.length > 256

    /** The words that [found] answers. */
    private var foundFor by mutableStateOf("")
    val answered: Boolean get() = found != null && foundFor == query.trim()
    private var failure by mutableStateOf<Pair<FileSearch, Throwable>?>(null)
    val searchError: Throwable? get() = failure?.takeIf { it.first == request }?.second
    private var latest = 0L

    val loaded: Boolean get() = "" in listings
    val empty: Boolean get() = listings[""]?.isEmpty() == true
    val rows: List<TreeRow> by derivedStateOf { val hits = found; if (query.isNotBlank() && hits != null) foundRows(hits.entries) else treeRows(listings, open) }

    fun toggle(connection: EnvironmentConnection?, path: String, scope: CoroutineScope) {
        if (path in open) { open = open - path; return }
        open = open + path
        if (path !in listings && connection != null) scope.launch { read(connection, path) }
    }

    /** Opens every folder on the way to a file. */
    fun reveal(path: String) {
        val parts = path.split('/').dropLast(1)
        open = open + parts.indices.map { parts.take(it + 1).joinToString("/") }
    }

    fun waits(path: String) = path in reading && path !in listings

    /** A [quiet] one that fails leaves what is there as it was. */
    suspend fun read(connection: EnvironmentConnection, folder: String, quiet: Boolean = false) {
        if (folder in reading) return
        reading += folder
        try {
            val answer = slots.withPermit { connection.ask("projects.listEntries", buildJsonObject { put("cwd", cwd); put("directoryPath", folder) }, FolderListing.serializer()) }
            listings[folder] = answer.entries
            if (folder.isEmpty()) cut = answer.truncated
            errors.remove(folder)
            // Folders that are gone take what was below them along.
            val gone = listings.keys.filter { it.isNotEmpty() && it.substringBeforeLast('/', "") == folder && answer.entries.none { entry -> entry.path == it } }
            gone.forEach { path -> listings.keys.removeAll { it == path || it.startsWith("$path/") }; open = open.filterNot { it == path || it.startsWith("$path/") }.toSet() }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (!quiet || folder !in listings) errors[folder] = error
        } finally {
            reading -= folder
        }
    }

    /** Reads everything that is open, for a screen that opened or a connection that came back. An agent may have changed it since. */
    suspend fun renew(connection: EnvironmentConnection) = coroutineScope {
        (listOf("") + open).map { async { read(connection, it, quiet = true) } }.awaitAll()
    }

    /** Reads what is missing or failed. */
    suspend fun fill(connection: EnvironmentConnection) = coroutineScope {
        (listOf("") + open).filter { it !in listings || it in errors }.map { async { read(connection, it) } }.awaitAll()
    }

    suspend fun refresh(connection: EnvironmentConnection) {
        refreshing = true
        try {
            coroutineScope { (listOf("") + open).map { async { read(connection, it) } }.awaitAll() }
            if (request.text.isNotEmpty()) search(connection)
        } finally {
            refreshing = false
        }
    }

    suspend fun search(connection: EnvironmentConnection) {
        val asked = request
        val attempt = ++latest
        // A refresh or a manual retry may still be answering after a new search has started.
        fun current() = attempt == latest && request == asked
        if (asked.text.isEmpty() || tooLong) { found = null; hits = null; failure = null; return }
        try {
            val flags = asked.options
            if (flags != null) {
                val answer = connection.ask("projects.searchContents", buildJsonObject {
                    put("cwd", cwd)
                    put("query", asked.text)
                    put("limit", 200)
                    put("caseSensitive", flags.caseSensitive)
                    put("wholeWord", flags.wholeWord)
                    put("useRegex", flags.useRegex)
                }, ContentMatches.serializer())
                if (!current()) return
                hits = answer
                hitsFor = asked
            } else {
                val answer = connection.ask("projects.searchEntries", buildJsonObject { put("cwd", cwd); put("query", asked.text.take(256)); put("limit", 200) }, FolderListing.serializer())
                if (!current()) return
                found = answer
                foundFor = asked.text
            }
            failure = null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (current()) failure = asked to error
        }
    }

    companion object {
        /** The last few folders stay as they were left. */
        private data class Folder(val computer: String, val cwd: String)
        private class Cached(val owner: WeakReference<EnvironmentConnection>, val model: FolderModel)
        private val recent = object : LinkedHashMap<Folder, Cached>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<Folder, Cached>) = size > 8
        }

        init { Spare.add { synchronized(recent) { recent.clear() } } }

        fun of(connection: EnvironmentConnection, cwd: String): FolderModel = synchronized(recent) {
            val key = Folder(connection.id, cwd)
            val held = recent[key]
            if (held != null && held.owner.get() === connection) return held.model
            FolderModel(connection.id, cwd).also { recent[key] = Cached(WeakReference(connection), it) }
        }

        internal fun forget(connection: EnvironmentConnection) {
            synchronized(recent) { recent.values.removeAll { it.owner.get() === connection } }
            FileReads.forget(connection)
        }
    }
}

/** Files on their way. Touching a row starts reading, so the file is often there when it opens. */
object FileReads {
    private const val ReuseMs = 5_000L
    private data class Path(val computer: String, val cwd: String, val name: String)
    private class Read(val owner: WeakReference<EnvironmentConnection>, val started: Long, val result: Deferred<FileText>)
    private val reads = object : LinkedHashMap<Path, Read>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Path, Read>) = size > 6
    }

    init { Spare.add { synchronized(reads) { reads.clear() } } }

    internal fun forget(connection: EnvironmentConnection) {
        synchronized(reads) { reads.values.removeAll { it.owner.get() === connection } }
    }

    fun start(connection: EnvironmentConnection, cwd: String, path: String, scope: CoroutineScope, again: Boolean = false): Deferred<FileText> = synchronized(reads) {
        val key = Path(connection.id, cwd, path)
        val now = SystemClock.elapsedRealtime()
        reads.values.removeAll { now - it.started !in 0L until ReuseMs || it.result.isCancelled || it.owner.get() == null }
        val held = reads[key]
        if (!again && held != null && held.owner.get() === connection) return held.result
        // A failed read belongs to its caller. The owning scope still cancels outstanding requests.
        val parent = SupervisorJob(scope.coroutineContext[Job])
        val read = scope.async(Dispatchers.IO + parent) {
            connection.ask("projects.readFile", buildJsonObject { put("cwd", cwd); put("relativePath", path) }, FileText.serializer())
        }
        read.invokeOnCompletion { parent.complete() }
        reads[key] = Read(WeakReference(connection), now, read)
        read
    }
}
