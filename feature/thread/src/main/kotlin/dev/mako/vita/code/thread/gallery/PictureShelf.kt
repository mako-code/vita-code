package dev.mako.vita.code.thread

import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.KnownPictures
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.PictureFiles
import dev.mako.vita.code.data.ThreadCache
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.data.ThreadRead
import dev.mako.vita.code.data.canReadChats
import dev.mako.vita.code.data.fetch
import dev.mako.vita.protocol.MdMediaKind
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.PictureSource
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.SeenPicture
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.mergePictures
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** No size of a picture, so it marks what was taken for one and is none. */
private val NoPicture = MediaSize(0, 0)

private const val RecentMs = 14 * 24 * 60 * 60_000L
private const val SlackMs = 5_000L

/** The computer looked and has no such file. Any other refusal says nothing about the file, also not that it knows no folder to look in. */
internal val RpcException.saysGone: Boolean get() = errorTag == "AssetWorkspaceAssetNotFoundError" || errorTag == "AssetAttachmentNotFoundError"

/** When something was last said or done in a thread. Its own `updatedAt` also moves when it is only pinned. */
internal val ThreadShell.lastDone: Long get() = maxOf(latestRunCompletedAt ?: 0, latestVisibleMessage?.updatedAt ?: 0, latestRunStartedAt ?: 0)

private val ThreadShell.works: Boolean get() = activityRunStatus != null

/**
 * The pictures of all threads, as far as this phone has read those. No computer keeps a list of them, so
 * they are found in the conversations that are saved here anyway. Nothing is followed and nothing goes on
 * while nobody looks.
 */
internal class PictureShelf(private val graph: Graph) {
    private val cache = ThreadCache.of(graph.context)
    private val index = graph.environments.pictures
    private val _looking = MutableStateFlow(false)
    private val turn = Mutex()
    private val fetching = Mutex()

    /** Null until the first look at what is saved. */
    val known: StateFlow<Map<ThreadKey, KnownPictures>?> = index.known

    /** Threads are being fetched. */
    val looking: StateFlow<Boolean> = _looking.asStateFlow()

    /** Reads what was known of [connections], and then the conversations saved since. */
    suspend fun open(connections: List<EnvironmentConnection>) = turn.withLock {
        withContext(Dispatchers.IO) {
            index.open(connections)
            for (connection in connections) {
                val rows = connection.shell.value.threads
                val saved = cache.savedAmong(connection.id, rows.keys)
                for (shell in saved.keys.mapNotNull(rows::get).sortedByDescending { it.updatedAt }) {
                    readCopy(connection, shell, saved.getValue(shell.id))
                }
            }
        }
    }

    fun of(key: ThreadKey): Flow<KnownPictures?> = known.map { it?.get(key) }.distinctUntilChanged()

    /** What is known of a single thread, without reading any other and without asking its computer. */
    suspend fun glance(connection: EnvironmentConnection, threadId: String) = turn.withLock {
        withContext(Dispatchers.IO) {
            val key = ThreadKey(connection.id, threadId)
            recall(key)
            connection.shell.value.threads[threadId]?.let { readCopy(connection, it) }
        }
    }

    /** Only what is noted already, which is a small file. */
    suspend fun recall(key: ThreadKey) = index.recall(key)

    private suspend fun readCopy(connection: EnvironmentConnection, shell: ThreadShell, copy: Long = cache.savedAt(connection.id, shell.id)) {
        val key = ThreadKey(connection.id, shell.id)
        if (copy == 0L || copy <= (known.value?.get(key)?.copyOf ?: 0)) return
        val read = ThreadRead(connection, shell.id)
        val state = cache.load(connection.id, shell.id) ?: return
        put(read, shell, state, copy)
    }

    /** What is said in an open thread, as it goes on. */
    suspend fun tell(read: ThreadRead, shell: ThreadShell?, state: ThreadState) = withContext(Dispatchers.Default) {
        if (state.rows.isNotEmpty()) put(read, shell, state, null)
    }

    private suspend fun put(read: ThreadRead, shell: ThreadShell?, state: ThreadState, copyOf: Long?) {
        val connection = read.connection
        val threadId = read.threadId
        val key = read.key
        val cwd = shell?.let { it.worktreePath ?: connection.shell.value.projects[it.projectId]?.workspaceRoot }
        index.update(key, streaming = copyOf == null) { before ->
            if (!read.current()) return@update null
            val parent = shell?.lineage?.takeIf { !it.listed }?.parentThreadId ?: before?.parent
            val pictures = mergePictures(before?.pictures.orEmpty(), state, threadId, cwd)
            val lost = before?.lost.orEmpty().let { all -> if (all.isEmpty()) all else pictures.mapTo(HashSet()) { it.id }.let { there -> all.filterKeys { it in there } } }
            val latest = state.rows.maxOfOrNull { it.item.updatedAt } ?: 0
            KnownPictures(threadId, parent, copyOf ?: before?.copyOf ?: 0, maxOf(before?.upTo ?: 0, latest), pictures, lost)
        }
    }

    private val ThreadRead.key get() = ThreadKey(connection.id, threadId)

    private suspend fun change(read: ThreadRead, to: (KnownPictures) -> KnownPictures) = index.update(read.key) {
        if (read.current()) it?.let(to) else null
    }

    internal class Unread(val count: Int, val next: List<Pair<EnvironmentConnection, ThreadShell>>)

    /** Count the whole backlog but retain only the next page (at most 24), newest first, stable on ties. */
    suspend fun unread(connections: List<EnvironmentConnection>, recent: Boolean, most: Int = 0): Unread = withContext(Dispatchers.Default) {
        val seen = known.value
        val next = ArrayList<Pair<EnvironmentConnection, ThreadShell>>(most)
        var count = 0
        for (connection in connections) {
            if (connection.link.value != Link.Online || !connection.scopes.value.canReadChats()) continue
            val now = connection.serverNow()
            for (shell in connection.shell.value.threads.values) {
                val last = shell.lastDone
                if (!shell.lineage.listed || shell.deletedAt != null || shell.archivedAt != null || last <= 0 || recent && now - last >= RecentMs) continue
                if (last <= (seen?.get(ThreadKey(connection.id, shell.id))?.upTo ?: 0) + SlackMs || cache.isOpen(connection.id, shell.id)) continue
                count++
                if (most == 0 || next.size == most && last <= next.last().second.lastDone) continue
                if (next.size == most) next.removeAt(next.lastIndex)
                val before = next.indexOfFirst { last > it.second.lastDone }
                next.add(if (before < 0) next.size else before, connection to shell)
            }
        }
        Unread(count, next)
    }

    /** Fetches [most] unread threads, one after the other, as a finished one is fetched anyway. */
    suspend fun lookThrough(connections: List<EnvironmentConnection>, most: Int, recent: Boolean): Boolean = fetching.withLock {
        val next = unread(connections, recent, most).next
        if (next.isEmpty()) return@withLock true
        var complete = true
        _looking.value = true
        try {
            for ((connection, shell) in next) {
                val read = ThreadRead(connection, shell.id)
                val state = cache.fetch(connection, shell.id)
                if (state != null) {
                    put(read, shell, state, cache.savedAt(connection.id, shell.id))
                    // One that says nothing new is not asked for again before something is done in it.
                    change(read) { it.copy(upTo = maxOf(it.upTo, shell.lastDone)) }
                } else if (read.current() && !cache.isOpen(connection.id, shell.id)) {
                    complete = false
                }
                delay(120)
            }
            complete
        } finally {
            _looking.value = false
        }
    }

    /** Reads the threads of agents that [parent] sent off, so that their pictures stand with its own. */
    suspend fun children(connection: EnvironmentConnection, parent: String, children: List<String>) {
        for (child in children.takeLast(12)) {
            val key = ThreadKey(connection.id, child)
            val shell = connection.shell.value.threads[child]
            val seen = known.value?.get(key)
            if (seen != null && (shell == null || !shell.works && shell.lastDone <= seen.upTo + SlackMs)) continue
            val read = ThreadRead(connection, child)
            val state = cache.load(connection.id, child)?.takeIf { shell == null } ?: cache.fetch(connection, child) ?: cache.load(connection.id, child) ?: continue
            put(read, shell, state, cache.savedAt(connection.id, child))
            if (known.value?.get(key)?.parent != parent) change(read) { it.copy(parent = parent) }
        }
    }

    /**
     * Only an omitted tool result needs a separate question. A picture we already know exists
     * supplies its dimensions when a visible tile loads it, including on an unmetered connection.
     * Each visit has its own queue. Leaving, going to the background or losing the connection
     * cancels outstanding work and an I/O failure cannot start a tight retry loop.
     */
    suspend fun inspect(computers: List<EnvironmentConnection>, chat: ThreadKey?) = withContext(Dispatchers.Default) {
        if (computers.isEmpty()) return@withContext
        val available = computers.map { host ->
            combine(host.link, host.scopes) { link, scopes ->
                host.takeIf { link == Link.Online && scopes.canReadChats() }
            }
        }
        combine(available) { live -> live.filterNotNull().associateBy { it.id } }.distinctUntilChanged().collectLatest { online ->
            if (online.isEmpty()) return@collectLatest
            // A change elsewhere in the gallery must not ask about a previously refused result again.
            val tried = HashSet<String>()
            known.filterNotNull().collect { all ->
                for ((key, seen) in all) {
                    val host = online[key.environmentId] ?: continue
                    if (chat != null && rootOf(key, all) != chat) continue
                    val read = ThreadRead(host, key.threadId)
                    if (!read.current()) continue
                    val found = HashMap<String, SeenPicture>()
                    for (picture in seen.pictures.asReversed()) {
                        if (!picture.guess || picture.size != null || picture.source !is PictureSource.Output) continue
                        currentCoroutineContext().ensureActive()
                        if (!read.current()) break
                        val id = picture.id
                        if (!tried.add(copyName(key, id, read.cacheTag))) continue
                        val ref = picture.target(host.id).asset ?: continue
                        try {
                            val size = graph.assets.url(ref).size
                            found[id] = picture.copy(size = size, guess = false)
                        } catch (error: RpcException) {
                            if (error.saysGone) found[id] = picture.copy(size = NoPicture, guess = false)
                        } catch (_: IOException) {
                            // Try again on the next visit or when the computer comes back.
                            break
                        }
                        if (found.size == 40) {
                            record(read, found)
                            found.clear()
                        }
                    }
                    if (found.isNotEmpty()) record(read, found)
                }
            }
        }
    }

    private suspend fun record(read: ThreadRead, found: Map<String, SeenPicture>) = change(read) { now ->
        now.copy(pictures = now.pictures.map { one ->
            val measured = found[one.id]
            if (measured == null || !one.guess) one else one.copy(size = measured.size, guess = false)
        })
    }

    fun isLost(key: ThreadKey, id: String): Boolean = known.value?.get(key)?.isLost(id) == true

    /** Remembers that the computer has no such picture any more, or that it is back. */
    suspend fun lost(read: ThreadRead, id: String, gone: Boolean) {
        if (!gone && known.value?.get(read.key)?.lost?.containsKey(id) != true) return
        // Serialized with finishCopy and manual retry. A late refusal cannot hide a local copy.
        change(read) {
            val missing = gone && !PictureFiles.hasHeader(PictureFiles.copy(graph.context, read.key, id))
            it.copy(lost = if (missing) it.lost + (id to System.currentTimeMillis()) else it.lost - id)
        }
    }

    /** Somebody wants to see [ids] after all, so the computer may be asked before the day is over. A file can be back after a change of branch. */
    suspend fun askAgain(read: ThreadRead, ids: Set<String>) = change(read) { it.copy(lost = it.lost - ids) }

    /** What loading the thumbnail told us about the picture or film. */
    fun learned(read: ThreadRead, id: String, size: MediaSize) {
        val now = known.value?.get(read.key) ?: return
        if (now.pictures.none { it.id == id && it.size == null }) return
        graph.scope.launch(Dispatchers.Default) {
            change(read) { it.copy(pictures = it.pictures.map { one -> if (one.id == id && one.size == null) one.copy(size = size) else one }) }
        }
    }

    companion object {
        fun of(graph: Graph): PictureShelf = graph.kept(PictureShelf::class.java) { PictureShelf(graph) }
    }
}

/** What saving, sharing and the viewer need of a picture. */
internal fun SeenPicture.target(environmentId: String): MediaTarget = when (val from = source) {
    is PictureSource.File -> MediaTarget(
        name, mimeTypeOf(name, if (film) MdMediaKind.Video else MdMediaKind.Image),
        asset = AssetRef(environmentId, mediaFile(from.threadId, from.path, from.hostOnly)), path = from.path,
    )
    is PictureSource.Output -> MediaTarget(say(R.string.thread_image_3, from.index + 1) + ".png", "image/png", asset = outputImageRef(environmentId, from.threadId, from.itemId, from.index))
    is PictureSource.Sent -> MediaTarget(from.name, from.mimeType, asset = attachmentRef(environmentId, from.id, from.name, from.mimeType))
    is PictureSource.Web -> MediaTarget(name, mimeTypeOf(name), url = from.url)
}
