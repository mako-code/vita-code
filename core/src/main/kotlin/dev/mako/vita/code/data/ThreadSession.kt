package dev.mako.vita.code.data

import android.os.SystemClock
import dev.mako.vita.code.core.R
import dev.mako.vita.protocol.HistoryPage
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.SocketClosedException
import dev.mako.vita.protocol.TextGapException
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TimelineRow
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.holds
import dev.mako.vita.protocol.needsTurnPage
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.placeIn
import dev.mako.vita.protocol.putPlace
import dev.mako.vita.protocol.reduce
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.threadPath
import dev.mako.vita.protocol.threadStateOf
import dev.mako.vita.protocol.turnItemDetailRevision
import dev.mako.vita.protocol.wantsEarlier
import dev.mako.vita.protocol.withOlder
import dev.mako.vita.protocol.withPlaced
import dev.mako.vita.protocol.withWork
import java.io.IOException
import java.lang.ref.WeakReference
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Don't recompress a whole conversation for each pause between tool calls or a
 * connection flag that isn't used on disk. A weak reference lets old pages go.
 * Finishing, waiting for input and starting a new turn bypass the longer interval.
 */
internal class ThreadSaves {
    private var last = WeakReference<ThreadState>(null)
    private var run: String? = null
    private var after = 0L
    private var deadline = Long.MAX_VALUE

    fun loaded(state: ThreadState) {
        last = WeakReference(state)
        run = null
        deadline = Long.MAX_VALUE
    }

    fun written(state: ThreadState, now: Long) {
        loaded(state)
        run = state.activeRun?.id
        after = now + Maximum
    }

    fun changed(state: ThreadState): Boolean {
        deadline = Long.MAX_VALUE
        if (state.sequence < 0) return false
        val saved = last.get() ?: return true
        if (saved === state) return false
        if (saved.sequence != state.sequence) return true
        // History and deferred work can change without advancing the sequence.
        if ((if (saved.live == state.live) saved else saved.copy(live = state.live)) != state) return true
        last = WeakReference(state)
        return false
    }

    fun waitMs(state: ThreadState, now: Long, awake: Boolean = true): Long {
        // A continuous stream must not postpone the save forever. The app can be
        // killed while the subscription is still lingering in the background.
        deadline = minOf(deadline, now + if (awake) Maximum else Quiet)
        if (awake && now < after && run != null) {
            val active = state.activeRun
            if (active?.status == "running" && active.id == run && state.requests.none { it.status == "pending" }) {
                deadline = minOf(deadline, after)
                return (deadline - now).coerceAtLeast(0L)
            }
        }
        return (deadline - now).coerceIn(0L, Quiet)
    }

    private companion object {
        const val Quiet = 2_500L
        const val Maximum = 30_000L
    }
}

/** What is happening to the older part of a conversation. */
data class HistoryLoad(
    /** A page for the top or a gap is on its way. */
    val loading: Boolean = false,
    val error: String? = null,
    /** Folds whose work is on its way, by the row that stands for them. */
    val work: Set<String> = emptySet(),
    val workErrors: Set<String> = emptySet(),
)

/** A permission refusal needs a change in access. Other read problems may clear by themselves. */
enum class ThreadReadError { Permission, Sync }

enum class ThreadPhase {
    /** Nothing to show yet. */
    Opening,

    /** Showing what this phone remembered. */
    Saved,
    Live,

    /** The machine says there is no such thread. */
    Missing,
}

/** Belongs to one pairing and one lifetime of a chat, including while a request is in flight. */
class ThreadRead(val connection: EnvironmentConnection, val threadId: String) {
    private val lifetime = connection.lifetime(threadId)
    val cacheTag: String? get() = lifetime?.tag
    fun current() = lifetime != null && lifetime === connection.lifetime(threadId)
}

/**
 * One open conversation: what it says, kept current while somebody looks at the app, and the way to its older parts.
 * Run it for as long as the screen is open. Reconnecting stays the connection's job.
 */
class ThreadSession(
    val connection: EnvironmentConnection,
    val threadId: String,
    private val cache: ThreadCache,
) {
    val source = ThreadRead(connection, threadId)
    private val _state = MutableStateFlow(ThreadState())
    private val _phase = MutableStateFlow(ThreadPhase.Opening)
    private val _history = MutableStateFlow(HistoryLoad())
    private val _error = MutableStateFlow<ThreadReadError?>(null)
    private val attempts = MutableStateFlow(0)
    private val saves = ThreadSaves()
    private var handledAttempt = 0
    val state: StateFlow<ThreadState> = _state.asStateFlow()
    val phase: StateFlow<ThreadPhase> = _phase.asStateFlow()
    val history: StateFlow<HistoryLoad> = _history.asStateFlow()

    /** Why the conversation could not be read, until it can. */
    val error: StateFlow<ThreadReadError?> = _error.asStateFlow()

    /** The connection can be healthy long after its subscription to just this conversation has ended. */
    fun retry() {
        if (connection.link.value != Link.Online) connection.wake()
        else if (_phase.value == ThreadPhase.Missing || _error.value != null) attempts.update { it + 1 }
    }

    private val writes = Mutex()
    private val paging = Mutex()
    private var deferTurns = true

    /** The message or step that somebody wants to go on reading at. The newest part of a long conversation comes with all from there on. */
    @Volatile var reading: String? = null

    /** So long it goes on once nobody looks at the app any more. */
    internal var lingerMs = 30_000L

    /** Counts snapshots, since pages asked for before one belong to the state it replaced. */
    @Volatile private var generation = 0

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun run() = withContext(Dispatchers.Default) {
        // Every word of an agent comes over the radio. Out of sight nobody reads it, and what was missed is asked for at once.
        connection.alertnessFlow.map { it == Alertness.Awake }.distinctUntilChanged()
            .transformLatest { looks -> if (!looks) delay(lingerMs); emit(looks) }
            .onStart { emit(true) }
            .combine(connection.removed(source)) { looks, deleted -> looks.takeUnless { deleted } }
            .distinctUntilChanged().collectLatest { looks ->
                when (looks) {
                    true -> keep()
                    false -> change { it.copy(live = false) }
                    null -> {
                        generation++
                        change { ThreadState() }
                        missing()
                    }
                }
            }
    }

    private suspend fun keep() {
        cache.opened(connection.id, threadId)
        try {
            read()
        } finally {
            cache.closed(connection.id, threadId)
        }
    }

    private suspend fun read() {
        coroutineScope {
            val held = _state.value.sequence
            // While nobody looked the end of its turn can have been saved, and without a connection that is the newest there is.
            if (held < 0 || connection.link.value != Link.Online) cache.load(connection.id, threadId)?.takeIf { it.sequence > held }?.let {
                replace(it)
                saves.loaded(it)
            }
            launch { keepSaved() }
            // A faster route can replace the socket without the link ever going offline.
            // Resume this read-only subscription from its last applied sequence so the old
            // socket can close as soon as its non-replayable requests finish.
            val online = connection.link.combine(connection.route) { link, route ->
                route?.id?.takeIf { link == Link.Online }
            }.distinctUntilChanged()
            online.combine(attempts) { route, attempt -> route to attempt }.collectLatest { (route, attempt) ->
                if (route != null) {
                    if (attempt != handledAttempt) {
                        handledAttempt = attempt
                        _error.value = null
                        _phase.value = if (_state.value.sequence >= 0) ThreadPhase.Saved else ThreadPhase.Opening
                    }
                    follow()
                } else change { it.copy(live = false) }
            }
        }
    }

    private suspend fun follow() {
        var failures = 0
        val pauses = StreamPauses()
        var gaps = TextGaps()
        while (true) {
            try {
                if (_state.value.placeIn(connection.eventLogId) == null) snapshot()?.let { replace(it) }
                val from = _state.value.placeIn(connection.eventLogId)
                pauses.began()
                connection.stream("orchestration.subscribeThread", buildJsonObject {
                    put("threadId", threadId)
                    putPlace(from)
                    put("requestCompletionMarker", true)
                    put("acceptBoundedSnapshot", true)
                    put("acceptDeferredWork", true)
                    if (deferTurns) put("acceptDeferredTurns", true)
                    put("acceptCompactTurnItems", true)
                    put("acceptPrunedOffWindowMessages", true)
                    put("acceptHistoryGap", true)
                    put("acceptDedupedBodies", true)
                    put("acceptCompactItemBodies", true)
                    if (gaps.deltas) put("acceptTextDeltas", true)
                }).collect { raw ->
                    val item = raw.obj() ?: return@collect
                    if (item["kind"].str() == "snapshot") generation++
                    change { with(connection) { it.reduce(item).inLog() } }
                    _error.value = null
                    failures = 0
                    _phase.value = if (_state.value.live) ThreadPhase.Live else if (_phase.value == ThreadPhase.Opening) ThreadPhase.Saved else _phase.value
                }
                // The server can end this one stream and keep the connection. Nothing says so later, so it is asked again
                // for what came since.
                change { it.copy(live = false) }
                delay(pauses.next())
            } catch (_: TextGapException) {
                change { it.copy(resumes = false) }
                delay(gaps.missed())
            } catch (_: SocketClosedException) {
                // The connection can have moved to a better route and this was the last to use the old one. When it is
                // gone altogether, whoever watches the link ends this.
                gaps = TextGaps()
                delay(250)
            } catch (error: RpcException) {
                change { it.copy(live = false, resumes = false) }
                if (error.isMissingThread()) return missing()
                if (error.errorTag == "EnvironmentScopeRequiredError" || error.errorTag == "EnvironmentOperationForbiddenError") {
                    _error.value = ThreadReadError.Permission
                    return
                }
                _error.value = ThreadReadError.Sync
                delay(250L shl failures.coerceAtMost(6))
                failures++
            } catch (_: MissingThread) {
                return missing()
            }
        }
    }

    private class MissingThread : Exception()

    // A provider or RPC method can also be "not found". Keep the offline copy in those cases.
    private fun RpcException.isMissingThread(): Boolean = when (errorTag) {
        "EnvironmentResourceNotFoundError", "ProjectionStoreThreadNotFoundError" -> true
        "OrchestrationV2GetThreadProjectionError" -> saysMissing
        else -> message?.contains("thread was not found", ignoreCase = true) == true ||
            message?.contains("thread not found", ignoreCase = true) == true
    }

    private fun missing() {
        _error.value = null
        _phase.value = ThreadPhase.Missing
    }

    private suspend fun snapshot(): ThreadState? = try {
        latestPage(connection, threadId, deferTurns)?.let { page -> reading?.let { withTimeoutOrNull(ReachMs) { page.reaching(it) } } ?: page }
    } catch (error: HttpStatusException) {
        if (error.status == 404 && error.errorTag == "EnvironmentResourceNotFoundError") throw MissingThread()
        null
    }

    private suspend fun replace(next: ThreadState) {
        generation++
        change { next }
        // A bounded HTTP snapshot does not mean the live stream has recovered.
        if (_phase.value == ThreadPhase.Opening) _phase.value = ThreadPhase.Saved
    }

    private suspend inline fun change(crossinline block: (ThreadState) -> ThreadState) =
        writes.withLock { publish(block(_state.value)) }

    private fun publish(next: ThreadState) {
        val before = _state.value
        _state.value = next
        if (!next.live) return
        if (!before.live || before.runs.isEmpty() != next.runs.isEmpty() || (next.runs.isEmpty() && next.nodes !== before.nodes)) {
            connection.rememberChild(source, next)
        }
    }

    @OptIn(FlowPreview::class)
    private suspend fun keepSaved() {
        suspend fun store(state: ThreadState, closing: Boolean = false) {
            if (state.sequence < 0) return
            if (!saves.changed(state) && (!closing || cache.retain(source))) return
            if (cache.save(source, state)) saves.written(state, SystemClock.elapsedRealtime())
        }
        try {
            _state.filter { it.sequence >= 0 }
                .combine(connection.alertnessFlow) { state, mode -> state to (mode == Alertness.Awake) }
                .debounce { (state, awake) -> saves.waitMs(state, SystemClock.elapsedRealtime(), awake) }
                .collect { (state, _) -> store(state) }
        } finally {
            withContext(NonCancellable) {
                if (!source.current()) return@withContext
                if (_phase.value == ThreadPhase.Missing) cache.delete(connection.id, threadId, source::current)
                else store(_state.value, closing = true)
            }
        }
    }

    private suspend fun page(cursor: String, through: String? = null, work: Boolean = false, detach: Boolean = false): HistoryPage {
        val query = buildMap {
            put("cursor", cursor)
            put("dedupeBodies", "1")
            put("compactItemBodies", "1")
            if (work) {
                put("view", "work")
            } else {
                put("deferWork", "1")
                if (deferTurns) put("deferTurns", "1")
            }
            if (detach) put("detach", "1")
            if (through != null) put("throughEntryId", through)
        }
        return HistoryPage.of(connection.get(threadPath(threadId, "history"), query).obj() ?: throw IOException("Empty page"))
    }

    /** Loads the turn before the oldest one here. Runs in [scope], so scrolling away does not stop it. */
    fun loadEarlier(scope: CoroutineScope) = scope.launch(Dispatchers.Default) {
        load { _state.value.historyCursor?.let { pageBack(it, gap = null) } }
    }

    fun loadGap(scope: CoroutineScope, seamItemId: String) = scope.launch(Dispatchers.Default) {
        load { _state.value.gaps.find { it.seamItemId == seamItemId }?.let { pageBack(it.cursor, it.afterOrdinal) } }
    }

    /** One at a time. Whoever only wants more of the same has it on its way already, and does not [wait]. */
    private suspend fun load(wait: Boolean = false, block: suspend () -> Unit) {
        if (wait) paging.lock() else if (!paging.tryLock()) return
        _history.update { it.copy(loading = true, error = null) }
        var failure: String? = null
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failure = Language.resources.getString(R.string.core_text_could_not_load_earlier_activity)
        } finally {
            _history.update { it.copy(loading = false, error = failure) }
            paging.unlock()
        }
    }

    private suspend fun pageBack(from: String, gap: Long?) {
        val started = generation
        var cursor = from
        var pages = 0
        var rows = 0
        while (true) {
            val page = page(cursor)
            if (generation != started) return
            val closes = gap != null && page.rows.any { it.item.type != "run_interrupt_request" && it.item.ordinal <= gap }
            val more = !closes && wantsEarlier(page, pages, rows)
            if (more && page.nextCursor == cursor) throw IOException("History did not advance")
            change { if (gap != null || page.detached) it.withPlaced(cursor, page) else it.withOlder(cursor, page) }
            if (!more) return
            pages++
            rows += page.size
            cursor = page.nextCursor ?: return
        }
    }

    /** Fills a fold the server had left out. True once its rows are here. */
    suspend fun loadWork(anchorId: String): Boolean = withContext(Dispatchers.Default) {
        fun deferred() = _state.value.rows.find { it.sourceItemId == anchorId }?.item?.deferredWork
        val first = deferred() ?: return@withContext true
        if (anchorId in _history.value.work) return@withContext false
        _history.update { it.copy(work = it.work + anchorId, workErrors = it.workErrors - anchorId) }
        var failed = true
        try {
            val started = generation
            var cursor: String? = first.cursor
            while (cursor != null) {
                val page = page(cursor, through = anchorId, work = true)
                if (generation != started) break
                if (first.needsTurnPage() && !page.deferredTurn) {
                    // This server cannot leave out whole turns after all, so it is asked again without.
                    deferTurns = false
                    snapshot()?.let { replace(it) }
                    break
                }
                change { it.withWork(anchorId, page) }
                if (page.nextCursor == cursor) throw IOException("Work history did not advance")
                cursor = page.nextCursor
            }
            failed = deferred() != null
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failed = true
        } finally {
            _history.update { it.copy(work = it.work - anchorId, workErrors = if (failed) it.workErrors + anchorId else it.workErrors) }
        }
        !failed
    }

    /** Brings an entry into the conversation, wherever it is. [entryId] is a message or an item. */
    suspend fun reveal(entryId: String, runId: String? = null): Boolean = withContext(Dispatchers.Default) {
        fun here() = _state.value.rows.any { it.isFor(entryId) }
        if (here()) return@withContext true
        // What is on its way already can bring it, or the fold it is in.
        load(wait = true) {
            if (here()) return@load
            val folded = _state.value.rows.filter { it.item.deferredWork?.deferredTurn == true && (runId == null || it.item.runId == runId) }.map { it.sourceItemId }.asReversed()
            for (anchor in if (runId == null) folded.take(2) else folded) {
                _history.first { anchor !in it.work }
                loadWork(anchor)
                if (here()) return@load
            }
            val started = generation
            // Every row missing here is older than the lowest gap, so that is where to ask from.
            val from = _state.value.gaps.lastOrNull()?.cursor ?: _state.value.historyCursor ?: return@load
            val pages = pagesTo(entryId, from)
            // Applied together, so the screen lands on the target in one step.
            if (generation == started) change { it.with(pages) }
        }
        here()
    }

    /** All from [entryId] on up to what [from] stands before, each page with the cursor it was asked with. */
    private suspend fun pagesTo(entryId: String, from: String): List<Pair<String, HistoryPage>> {
        val held = ArrayList<Pair<String, HistoryPage>>()
        var cursor = from
        while (true) {
            val page = page(cursor, through = entryId, detach = true)
            held += cursor to page
            if (page.rows.any { it.isFor(entryId) } || page.detached || !page.hasMore) return held
            val next = page.nextCursor ?: return held
            if (next == cursor) throw IOException("History did not advance")
            cursor = next
        }
    }

    private fun TimelineRow.isFor(entryId: String) = sourceItemId == entryId || item.messageId == entryId

    /** What a fork took over counts by numbers of its own, so a page that follows the top goes in front of it, whatever its numbers. */
    private fun ThreadState.with(pages: List<Pair<String, HistoryPage>>): ThreadState =
        pages.fold(this) { all, (at, page) -> if (!all.holds(at)) all else if (page.detached || at != all.historyCursor) all.withPlaced(at, page) else all.withOlder(at, page) }

    /** This page with all before it from [entryId] on. As it is where that can't be had. */
    private suspend fun ThreadState.reaching(entryId: String): ThreadState {
        if (rows.any { it.isFor(entryId) }) return this
        val from = gaps.lastOrNull()?.cursor ?: historyCursor ?: return this
        return try {
            with(pagesTo(entryId, from))
        } catch (_: IOException) {
            this
        }
    }

    private companion object {
        /** So long the newest part of a conversation waits for what stands before it. */
        const val ReachMs = 4_000L
    }

    private val details = object : LinkedHashMap<String, TurnItem>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TurnItem>) = size > 48
    }

    /** An entry with everything the conversation leaves out. Null when the machine no longer has it. */
    suspend fun detail(ownerThreadId: String, item: TurnItem): TurnItem? {
        val revision = turnItemDetailRevision(item)
        val key = "$ownerThreadId ${item.id} $revision"
        if (revision != "live") synchronized(details) { details[key] }?.let { return it }
        val found = connection.call("orchestration.getTurnItem", buildJsonObject {
            put("threadId", ownerThreadId)
            put("itemId", item.id)
            put("revision", revision)
        }).obj()?.get("item").obj()?.let { WireJson.decodeFromJsonElement(TurnItem.serializer(), it) }
        if (found != null && revision != "live") synchronized(details) { details[key] = found }
        return found
    }
}

/**
 * The recent part of a thread, without following it. Large and quick to give up on: without it the socket sends
 * the same snapshot. Null when it can't be had now.
 */
internal suspend fun latestPage(connection: EnvironmentConnection, threadId: String, deferTurns: Boolean = true): ThreadState? = try {
    withTimeoutOrNull(6_000) {
        threadStateOf(
            connection.get(
                threadPath(threadId, "bounded"),
                buildMap {
                    put("compactTurnItems", "1")
                    put("dedupeBodies", "1")
                    put("compactItemBodies", "1")
                    put("pruneOffWindowMessages", "1")
                    put("deferWork", "1")
                    if (deferTurns) put("deferTurns", "1")
                    put("historyGap", "1")
                },
            ).obj() ?: return@withTimeoutOrNull null,
        )
    }
} catch (error: HttpStatusException) {
    throw error
} catch (_: IOException) {
    null
}
