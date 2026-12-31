package dev.mako.vita.code.review.issue

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Kept
import dev.mako.vita.code.data.pairing
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.ToldException
import dev.mako.vita.code.review.say
import dev.mako.vita.protocol.review.CreatedIssue
import dev.mako.vita.protocol.review.IssueDraft
import dev.mako.vita.protocol.review.IssueScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

@Serializable
internal data class IssueAddress(val pairing: String, val scope: IssueScope)

@Serializable
private data class LocalIssue(val address: IssueAddress, val draft: IssueDraft)

/** One unfinished issue per destination. Drafts are encrypted on this phone and never enter the outbox. */
internal class IssueDrafts(private val graph: Graph) {
    private var saved by mutableStateOf<List<LocalIssue>?>(null)
    val loaded get() = saved != null
    private val writing = Mutex()
    private var later: Job? = null

    init {
        graph.scope.launch(Dispatchers.Main) {
            val kept = withContext(Dispatchers.IO) { graph.vault.await(Name, Format) }
            saved = (kept as? Kept.Some)?.value.orEmpty()
            combine(graph.environments.connections, graph.environments.whole) { all, whole ->
                all?.takeIf { whole }?.mapTo(HashSet()) { it.saved.pairing }
            }.filterNotNull().distinctUntilChanged().collect { paired ->
                val before = saved.orEmpty()
                val left = before.filter { it.address.pairing in paired }
                if (left.size != before.size) {
                    saved = left
                    flush()
                }
            }
        }
    }

    operator fun get(address: IssueAddress): IssueDraft = saved?.find { it.address == address }?.draft ?: IssueDraft()

    fun keep(address: IssueAddress, draft: IssueDraft) {
        if (!loaded || graph.environments.connections.value.orEmpty().none { it.saved.pairing == address.pairing }) return
        val rest = saved.orEmpty().filterNot { it.address == address }
        saved = if (draft == IssueDraft()) rest else rest + LocalIssue(address, draft)
        later?.cancel()
        later = graph.scope.launch { delay(200); flush() }
    }

    fun finishWriting() {
        if (later?.isActive != true) return
        later?.cancel()
        later = null
        graph.scope.launch { flush() }
    }

    private suspend fun flush() = withContext(Dispatchers.IO) {
        writing.withLock { graph.vault.save(Name, Format) { checkNotNull(saved) } }
    }

    /** The tracker has no idempotency key. A restart during the call must not offer a blind second submission. */
    suspend fun create(address: IssueAddress, draft: IssueDraft, ready: () -> Boolean, post: suspend () -> CreatedIssue): CreatedIssue =
        withContext(Dispatchers.Main.immediate) {
            if (draft.unconfirmed || this@IssueDrafts[address] != draft || !ready()) throw ToldException(say(R.string.review_connect_to_change))
            keep(address, draft.copy(unconfirmed = true, submittedTitle = draft.title.trim()))
            if (!flush()) {
                keep(address, draft)
                throw ToldException(say(R.string.review_drafts_unsaved))
            }
            if (!ready()) {
                keep(address, draft)
                throw ToldException(say(R.string.review_connect_to_change))
            }
            val result = post()
            keep(address, IssueDraft())
            flush()
            result
        }

    companion object {
        const val Name = "issue-drafts"
        private val Format = ListSerializer(LocalIssue.serializer())
        fun of(graph: Graph): IssueDrafts = graph.kept(IssueDrafts::class.java) { IssueDrafts(graph) }
    }
}
