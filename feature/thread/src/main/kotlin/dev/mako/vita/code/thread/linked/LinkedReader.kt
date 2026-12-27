package dev.mako.vita.code.thread

import androidx.compose.runtime.Immutable
import dev.mako.vita.code.data.ChatAccess
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.FeedActivity
import dev.mako.vita.protocol.FeedCache
import dev.mako.vita.protocol.FeedEntry
import dev.mako.vita.protocol.LinkedThreadFollower
import dev.mako.vita.protocol.LinkedThreadSource
import dev.mako.vita.protocol.LinkedThreadView
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdOptions
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.buildThreadFeed
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.parseMarkdown
import dev.mako.vita.protocol.readDirectives
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.turnItemDetailRevision
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A thread on a machine that [viaEnvironmentId] links to. [label] is empty until the machine's name is known. */
@Immutable
data class LinkedTarget(val viaEnvironmentId: String, val environmentId: String, val threadId: String, val label: String, val title: String)

/** Opens a thread on a machine that this conversation's one links to: its own screen where the phone is connected to it, else read-only. */
fun ThreadHost.openLinkedThread(viaEnvironmentId: String, environmentId: String, threadId: String, title: String) =
    openLinkedThread(graph, navigator, LinkedTarget(viaEnvironmentId, environmentId, threadId, "", title))

internal fun openLinkedThread(graph: Graph, navigator: Navigator, target: LinkedTarget) {
    val own = graph.environments.find(target.environmentId)
    val via = graph.environments.find(target.viaEnvironmentId)
    if (own?.link?.value == Link.Online || via == null || via === own) {
        if (own == null) navigator.toast(say(R.string.thread_this_phone_cant_reach_the_computer))
        else navigator.open(Route.Thread(target.environmentId, target.threadId, target.title))
        return
    }
    navigator.sheet { close -> LinkedThreadSheet(target.copy(label = target.label.ifEmpty { own?.saved?.label.orEmpty() }), via, close) }
}

/** The machines this one links to. Names can change and belong only to the session that asked. */
suspend fun EnvironmentConnection.linkedMachines(): Map<String, String> {
    val access = chatAccess.value ?: return emptyMap()
    val known = access.linkedNames
    if (known != null && System.nanoTime() - known.timeNanos < TimeUnit.SECONDS.toNanos(10)) return known.labels
    val names = try {
        call("peerLinks.names").obj()?.get("links").arr().orEmpty().mapNotNull { it.obj() }
            .associate { it["environmentId"].str().orEmpty() to it["label"].str().orEmpty() }
            .also { access.linkedNames = ChatAccess.Names(it, System.nanoTime()) }
    } catch (_: RpcException) {
        emptyMap()
    } catch (_: IOException) {
        known?.labels.orEmpty()
    }
    return if (chatAccess.value === access) names else emptyMap()
}

/** Reads one linked thread through the machine that links to its own. */
internal class LinkedReader(private val via: EnvironmentConnection, private val target: LinkedTarget, access: ChatAccess) {
    private val views = access.linkedThreads
    private val key = target.environmentId to target.threadId
    private val _view = MutableStateFlow(views[key] ?: LinkedThreadView())
    private val _failure = MutableStateFlow<Throwable?>(null)
    private var follower: LinkedThreadFollower? = null
    val view: StateFlow<LinkedThreadView> = _view.asStateFlow()

    /** Why reading ended for good. */
    val failure: StateFlow<Throwable?> = _failure.asStateFlow()

    private fun asks(more: JsonObjectBuilder.() -> Unit = {}): JsonObject = buildJsonObject {
        put("environmentId", target.environmentId)
        put("threadId", target.threadId)
        more()
    }

    private val source = object : LinkedThreadSource {
        override fun items(acceptTextDeltas: Boolean, ifSnapshotMatches: String?): Flow<JsonObject> = flow {
            via.link.first { it == Link.Online }
            emitAll(
                via.stream("peerLinks.subscribeThread", asks {
                    put("ifSnapshotMatches", ifSnapshotMatches)
                    put("acceptCompactTurnItems", true)
                    put("acceptDedupedBodies", true)
                    if (acceptTextDeltas) put("acceptTextDeltas", true)
                    put("acceptCompactItemBodies", true)
                }).map { it.obj() ?: JsonObject(emptyMap()) },
            )
        }

        override suspend fun historyPage(cursor: String): JsonObject =
            via.call("peerLinks.threadHistoryPage", asks { put("cursor", cursor) }).obj() ?: throw IOException("The answer held no page")
    }

    /** Runs for as long as someone looks at the thread. */
    suspend fun follow() = withContext(Dispatchers.Default) {
        _failure.value = null
        val following = LinkedThreadFollower(source, views[key]).also { follower = it }
        try {
            following.views.collect {
                views[key] = it
                _view.value = it
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            _failure.value = error
        }
    }

    fun loadEarlier() {
        follower?.loadEarlier()
    }

    /** Everything about one step, also what the stream leaves out. Null when the machine no longer has it. */
    suspend fun item(activity: FeedActivity): TurnItem? {
        val answer = via.call("peerLinks.threadItem", buildJsonObject {
            put("environmentId", target.environmentId)
            put("threadId", activity.row.sourceThreadId)
            put("itemId", activity.row.sourceItemId)
            put("revision", turnItemDetailRevision(activity.item))
        })
        return answer.obj()?.get("item").obj()?.let { WireJson.decodeFromJsonElement(TurnItem.serializer(), it) }
    }
}

/** One row of the read-only view. */
@Immutable
internal sealed interface LinkedLine {
    val key: String

    data class Prompt(override val key: String, val text: String) : LinkedLine
    data class Words(override val key: String, val block: MdBlock) : LinkedLine
    data class Step(override val key: String, val activity: FeedActivity) : LinkedLine
}

/** Turns a thread into rows, newest first. Reuses what it made of the entries that did not change. */
internal class LinkedLines {
    private val cache = FeedCache()
    private var parsed = HashMap<String, Pair<String, List<MdBlock>>>()

    /** What needs the thread's own machine to be shown, such as files, pictures and pages, is left out. */
    fun of(state: ThreadState): List<LinkedLine> {
        val next = HashMap<String, Pair<String, List<MdBlock>>>()
        val lines = ArrayList<LinkedLine>()
        fun words(id: String, text: String, finished: Boolean = true) {
            val shown = readDirectives(text, finished).text
            val blocks = parsed[id]?.takeIf { it.first == shown } ?: (shown to parseMarkdown(shown, MdOptions(files = false, document = id)))
            next[id] = blocks
            blocks.second.forEachIndexed { index, block -> if (block !is MdBlock.Media) lines += LinkedLine.Words("$id#$index", block) }
        }
        for (entry in buildThreadFeed(state, cache)) when (entry) {
            is FeedEntry.Message -> if (entry.text.isNotBlank()) { if (entry.fromUser) lines += LinkedLine.Prompt(entry.id, entry.text) else words(entry.id, entry.text, !entry.streaming) }
            is FeedEntry.Sent -> words(entry.id, entry.text)
            is FeedEntry.Group -> entry.activities.mapTo(lines) { LinkedLine.Step("${entry.id}/${it.id}", it) }
            else -> Unit
        }
        parsed = next
        lines.reverse()
        return lines
    }
}
