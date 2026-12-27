package dev.mako.vita.protocol

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class LinkedOpen { Direct, Linked, Unavailable }

/**
 * How this phone opens a thread on [environmentId] that something on [viaEnvironmentId] points at. Its own
 * connection always wins, since it can do more than read. [ownConnected] is null for a machine it never paired with.
 */
fun linkedThreadOpen(environmentId: String, viaEnvironmentId: String, ownConnected: Boolean?, linked: Boolean): LinkedOpen = when {
    environmentId == viaEnvironmentId || ownConnected == true -> LinkedOpen.Direct
    linked -> LinkedOpen.Linked
    // Its own screen says that the machine is offline.
    ownConnected == false -> LinkedOpen.Direct
    else -> LinkedOpen.Unavailable
}

data class LinkedFailure(
    val title: String,
    val detail: String,
    /** Reading again can work without anyone changing something first. */
    val retryable: Boolean,
)

private const val ReadErrorTag = "PeerLinkThreadReadError"

private fun reasonOf(error: Throwable): String? = (error as? RpcException)?.takeIf { it.errorTag == ReadErrorTag }?.error.obj()?.get("reason").str()

/** Why a thread could not be read. [via] and [label] are what this phone calls the two machines. */
fun linkedFailure(error: Throwable, via: String, label: String): LinkedFailure {
    val said = error.message.orEmpty()
    val known = (error as? RpcException)?.takeIf { it.errorTag == ReadErrorTag }?.error.obj()
        // A machine from before linked threads answers with an unknown method.
        ?: return LinkedFailure(threadWords.linkedReadFailed(via), said.ifEmpty { threadWords.linkedNeedsUpdate(via) }, true)
    val name = known["label"].str() ?: label
    return when (known["reason"].str()) {
        "disabled" -> LinkedFailure(threadWords.linksOff(via), said.ifEmpty { threadWords.linksOffDetail() }, false)
        "unknown_link" -> LinkedFailure(threadWords.notLinked(via, name), threadWords.notLinkedDetail(via), false)
        "expired" -> LinkedFailure(threadWords.linkExpired(via, name), threadWords.linkExpiredDetail(via), false)
        "rejected" -> LinkedFailure(threadWords.linkedReadRefused(name), said, false)
        "thread_not_found" -> LinkedFailure(threadWords.linkedThreadGone(name), threadWords.linkedThreadGoneDetail(), false)
        "incompatible" -> LinkedFailure(threadWords.machineNeedsUpdate(name), said, false)
        else -> LinkedFailure(threadWords.machineNotAnswering(name, via), said, true)
    }
}

private val workingStatuses = setOf("preparing", "queued", "starting", "running", "waiting")

fun ThreadState.isLinkedWorking(): Boolean = feedRun()?.status in workingStatuses || runlessWorkSince() != null

/** Where a thread on a linked machine is read from. */
interface LinkedThreadSource {
    /** The thread's stream. [ifSnapshotMatches] names the snapshot this phone still has. */
    fun items(acceptTextDeltas: Boolean, ifSnapshotMatches: String?): Flow<JsonObject>
    suspend fun historyPage(cursor: String): JsonObject
}

private data class Window(val sequence: Long, val cursor: String)

/** What a view holds of a thread on a linked machine. */
data class LinkedThreadView(
    val state: ThreadState? = null,
    /** Why the stream stopped, while it waits to ask again. */
    val error: Throwable? = null,
    val loading: Boolean = false,
    val historyFailed: Boolean = false,
    /** The thread as it was sent, kept while nothing has changed it. */
    val snapshot: JsonObject? = null,
    val history: History? = null,
) {
    /** How far back the history has been read. It outlives a reconnect, so that what was read comes back. */
    data class History(val sequence: Long, val cursor: String, val nextCursor: String?, val restoreThrough: Pair<String, String>?)
}

const val LINKED_RETRY_MS = 15_000L
private const val MaxTextResyncs = 2
private const val ResyncDelayMs = 250L

/**
 * Follows a thread on a linked machine for as long as [views] is collected. A machine that stops answering is
 * asked again after a while, with what was read kept. Any other failure ends the flow with that error.
 */
class LinkedThreadFollower(private val source: LinkedThreadSource, private val previous: LinkedThreadView? = null) {
    private val taps = Channel<Unit>(Channel.CONFLATED)

    /** Loads the turns before the ones shown. Does nothing while a page loads or none is left. */
    fun loadEarlier() {
        taps.trySend(Unit)
    }

    private sealed interface Event {
        class Item(val attempt: Int, val item: JsonObject) : Event
        class Ended(val attempt: Int, val error: Throwable?) : Event
        class Page(val request: Request, val page: Result<JsonObject>) : Event
        data object Earlier : Event
    }

    private class Request(val window: Window, val cursor: String, val restores: Boolean, val pages: Int = 0, val rows: Int = 0)

    val views: Flow<LinkedThreadView> = channelFlow {
        // Without a buffer, the stream is acknowledged only once its item has been handled.
        val events = Channel<Event>()
        launch { for (tap in taps) events.send(Event.Earlier) }
        Run(this, events) { send(it) }.follow()
    }

    private inner class Run(private val scope: CoroutineScope, private val events: Channel<Event>, private val show: suspend (LinkedThreadView) -> Unit) {
        private var view = previous?.copy(error = null, loading = false, historyFailed = false) ?: LinkedThreadView()
        private var window: Window? = null
        private var requested = false
        private var resyncs = 0
        private var attempt = 0
        private var reading: Job? = null
        private var paging: Job? = null
        private var cached: JsonObject? = null

        /** False until this run has read a thread of its own. Until then the one kept from before is shown. */
        private var own = false

        suspend fun follow() {
            if (view.state != null) show(view)
            start(0)
            for (event in events) when (event) {
                is Event.Item -> if (event.attempt == attempt) item(event.item)
                is Event.Ended -> if (event.attempt == attempt && ended(event.error)) break
                is Event.Page -> page(event)
                Event.Earlier -> {
                    val from = window
                    val cursor = view.state?.historyCursor
                    if (!requested && from != null && cursor != null) request(Request(from, cursor, restores = false))
                }
            }
            scope.coroutineContext[Job]?.children?.forEach { it.cancel() }
        }

        private fun start(waitMs: Long) {
            reading?.cancel()
            val mine = ++attempt
            reading = scope.launch {
                delay(waitMs)
                // Text that didn't line up always needs a fresh snapshot.
                val held = view.snapshot.takeIf { resyncs == 0 }
                cached = held
                val end = try {
                    source.items(resyncs < MaxTextResyncs, held?.get("snapshotHash").str()).collect { events.send(Event.Item(mine, it)) }
                    null
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (error: Exception) {
                    error
                }
                events.send(Event.Ended(mine, end))
            }
        }

        /** Whether that was the end of it. */
        private suspend fun ended(error: Throwable?): Boolean {
            when {
                error == null -> return true
                error is SocketClosedException -> start(50)
                reasonOf(error) == "unreachable" -> {
                    update(view.copy(error = error))
                    start(LINKED_RETRY_MS)
                }
                else -> throw error
            }
            return false
        }

        private suspend fun update(next: LinkedThreadView) {
            view = next
            show(next)
        }

        private suspend fun item(sent: JsonObject) {
            // Only the first item can say that the kept snapshot still holds.
            val item = if (sent["kind"].str() == "synchronized") cached ?: sent else sent
            cached = null
            if (item["kind"].str() == "snapshot") return snapshot(item)
            val state = view.state
            if (!own || state == null) return
            val next = try {
                state.reduce(item)
            } catch (_: TextGapException) {
                resyncs++
                start(if (resyncs <= MaxTextResyncs) 0 else ResyncDelayMs shl minOf(resyncs - MaxTextResyncs - 1, 6))
                return
            }
            update(view.copy(state = next, snapshot = view.snapshot.takeIf { next === state || item["kind"].str() == "synchronized" }, error = null))
        }

        private suspend fun snapshot(item: JsonObject) {
            var state = threadStateOf(item)
            val kept = view.state
            val loaded = view.history
            val from = state.historyCursor?.let { Window(state.sequence, it) }
            var history: LinkedThreadView.History? = null
            if (from != null && kept != null && loaded != null) {
                // A machine restored from a backup can be at the same number again and hold other turns.
                val same = kept.sequence == from.sequence && kept.rows.takeLast(state.rows.size).map { it.key } == state.rows.map { it.key }
                if (same && (from.sequence > loaded.sequence || from.cursor == loaded.cursor)) {
                    // Nothing changed since, so what was read before still fits in front.
                    val page = HistoryPage(kept.rows, kept.subagents, kept.messages, loaded.nextCursor, loaded.nextCursor != null, false, false, false)
                    state = state.withOlder(from.cursor, page)
                    history = loaded.copy(sequence = from.sequence, cursor = from.cursor)
                } else if (from.sequence > kept.sequence) {
                    val oldest = loaded.restoreThrough ?: kept.rows.firstOrNull()?.key
                    if (oldest != null && state.rows.none { it.key == oldest }) {
                        history = LinkedThreadView.History(from.sequence, from.cursor, from.cursor, oldest)
                    }
                }
            }
            own = true
            window = from
            requested = false
            paging?.cancel()
            val cursor = state.historyCursor
            update(
                LinkedThreadView(
                    state.copy(live = true), loading = from != null && cursor != null && history?.restoreThrough != null,
                    snapshot = item.takeIf { "snapshotHash" in it }, history = history,
                ),
            )
            if (from != null && cursor != null && history?.restoreThrough != null) request(Request(from, cursor, restores = true))
        }

        private val TimelineRow.key get() = sourceThreadId to sourceItemId

        private suspend fun request(request: Request) {
            requested = true
            if (!view.loading) update(view.copy(loading = true, historyFailed = false))
            paging = scope.launch {
                val page = try {
                    Result.success(source.historyPage(request.cursor))
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Result.failure(error)
                }
                events.send(Event.Page(request, page))
            }
        }

        private suspend fun page(event: Event.Page) {
            val request = event.request
            val state = view.state
            // A snapshot since the request replaced the thread and its cursor.
            if (window != request.window || state == null || state.historyCursor != request.cursor) return
            requested = false
            val answer = event.page.getOrNull()
            val page = answer?.let(HistoryPage::of)
            if (page == null || (answer["snapshotSequence"].long() ?: 0) < request.window.sequence || page.hasMore && page.nextCursor == request.cursor) {
                return update(view.copy(loading = false, historyFailed = true))
            }
            val next = state.withOlder(request.cursor, page)
            val cursor = next.historyCursor
            val missing = view.history?.restoreThrough?.takeIf { row -> cursor != null && next.rows.none { it.key == row } }
            val further = when {
                cursor == null -> null
                missing != null -> Request(request.window, cursor, restores = true)
                !request.restores && wantsEarlier(page, request.pages, request.rows) ->
                    Request(request.window, cursor, restores = false, request.pages + 1, request.rows + page.size)
                else -> null
            }
            update(
                view.copy(
                    state = next, loading = further != null, historyFailed = false,
                    history = LinkedThreadView.History(request.window.sequence, request.window.cursor, cursor, missing),
                ),
            )
            if (further != null) request(further)
        }
    }
}

// Pairing with a linked machine

sealed interface LinkedPairing {
    /** This phone paired with the machine and saved it. */
    data object Connected : LinkedPairing

    /** No address the linking machine knows answers from here. */
    data class Unreachable(val label: String) : LinkedPairing

    /** The user has to pair with a code of their own, at [host] when one is known. */
    data class Manual(val label: String, val host: String?) : LinkedPairing
}

/**
 * Connects this phone to a machine that another one links to. That one gets a one-time code, and the phone spends
 * it at an address it can reach itself. [reached] gives the first of the addresses that answers as that machine.
 *
 * The code is not bound to this phone, and an answer only claims to be that machine. So it is spent only where
 * nobody else can read it or answer ([isPrivateWay]). At any other address the user pairs with a code of their own.
 * [vpn] says whether one runs on the phone.
 */
suspend fun pairThroughLink(
    label: String,
    pairing: JsonObject?,
    vpn: Boolean,
    reached: suspend (List<String>) -> String?,
    pair: suspend (host: String, code: String) -> Boolean,
): LinkedPairing {
    if (pairing == null) return LinkedPairing.Manual(label, null)
    val name = pairing["label"].str() ?: label
    val urls = pairing["urls"].arr().orEmpty().mapNotNull { it.str() }
    val private = reached(urls.filter { it.toHttpUrlOrNull()?.isPrivateWay(vpn) == true })
    val host = private ?: reached(urls)
    val code = pairing["credential"].str().takeIf { pairing["type"].str() == "credential" } ?: return LinkedPairing.Manual(name, host ?: urls.firstOrNull())
    if (host == null) return LinkedPairing.Unreachable(name)
    return if (private != null && pair(private, code)) LinkedPairing.Connected else LinkedPairing.Manual(name, host)
}
