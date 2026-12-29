package dev.mako.vita.code.review

import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateList
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Kept
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.data.since
import dev.mako.vita.code.review.pull.FileMarks
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.protocol.lately
import dev.mako.vita.protocol.review.IssueEntry
import dev.mako.vita.protocol.review.PullEntry
import dev.mako.vita.protocol.review.PullListControls
import dev.mako.vita.protocol.review.PullRef
import dev.mako.vita.protocol.review.RepositoryChoice
import dev.mako.vita.protocol.review.ReviewDraft
import dev.mako.vita.protocol.review.SavedIssueView
import dev.mako.vita.protocol.review.SavedPullView
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/** Choices of this phone that belong to reviewing. */
object ReviewPrefs {
    val ignoreWhitespace = pref("reviewIgnoreWhitespace", false)
    val hideTests = pref("hideTestFiles", false)
    val hideViewed = pref("hideViewedFiles", false)

    /** Markdown files open as what they say, or as they are written. */
    val markdownPreview = pref("markdownPreview", true)
    val mergeMethod = pref<String?>("pullRequestMergeMethod", null)
    val showBots = pref("pullRequestShowBots", false)
    val showResolved = pref("pullRequestShowResolved", false)
    val newestFirst = pref("pullRequestNewestFirst", true)

    /** branch-range, working-tree or latest-turn. */
    val reviewSource = pref("reviewDefaultSection", "branch-range")
    val pullEnvironment = pref<String?>("pullRequestListEnvironment", null)

    /** By environment, with an empty name for all of them together. */
    val pullControls = pref("pullRequestListControls", emptyMap<String, PullListControls>())

    /** Which repositories pull requests and issues are listed of, whatever else they are filtered by. */
    val repositories = pref("reviewRepositories", RepositoryChoice())
    val pullViews = pref("pullRequestSavedViews", emptyList<SavedPullView>())
    val issueViews = pref("issueSavedViews", emptyList<SavedIssueView>())
}

/** What the screens of this area share while the app runs, and the drafts that outlive it. */
@OptIn(FlowPreview::class)
class ReviewStore(private val graph: Graph) {
    val cache = AnswerCache(File(graph.context.cacheDir, "review"))

    /** Repositories that no project is named after, by their keys. Only pull requests and issues tell of them, and only while they are read. */
    val repositoriesSeen = mutableStateMapOf<String, String>()

    /** What a list already knows about a pull request or an issue, to open it with. */
    val pulls = lately<String, PullEntry>(500)
    val issues = lately<String, IssueEntry>(500)

    /** Files ticked off in a thread's changes. */
    val read = ReadFiles(File(graph.context.filesDir, "read-files.json"), graph.environments, graph.scope)
    val sources = lately<String, String>(200)

    /** Files ticked off in a pull request, by its key. Its page and its changes show the same ones. */
    private val marks = lately<String, FileMarks>(200)
    internal fun marks(key: String): FileMarks = synchronized(marks) { marks.getOrPut(key) { FileMarks() } }

    /** What the lists hold, as long as they have been read since the app started. The bar says it beside their names. */
    internal var pullsNow by mutableStateOf<ListNow?>(null)
    internal var issuesNow by mutableStateOf<ListNow?>(null)

    /** Counts changes made to issues here, so that the list behind them is read again. */
    var issueChanges by mutableIntStateOf(0)

    /** Counts what was changed on pull requests here, for hosts whose computer does not tell of it. */
    var pullChanges by mutableIntStateOf(0)

    val routes = PullRoutes(graph)

    private val sendings = HashMap<String, Sending>()
    internal fun sending(key: String): Sending = synchronized(sendings) { sendings.getOrPut(key) { Sending(graph.scope) } }

    /** Whose turn it is among the changes to one pull request, by its key. */
    private val turns = HashMap<String, Mutex>()
    internal fun turn(key: String): Mutex = synchronized(turns) { turns.getOrPut(key) { Mutex() } }

    /** Changes to a pull request that are on their way, by its key. They go on when its page is left. */
    private val running = HashMap<String, SnapshotStateList<String>>()
    internal fun running(key: String): SnapshotStateList<String> = synchronized(running) { running.getOrPut(key) { mutableStateListOf() } }

    /** The same changes as somebody reads them, with those that failed, by the key of what they change. */
    private val pending = HashMap<String, SnapshotStateList<PendingAct>>()
    internal fun pending(key: String): SnapshotStateList<PendingAct> = synchronized(pending) { pending.getOrPut(key) { mutableStateListOf() } }

    /** Texts that are being changed and not saved yet, by what they belong to. */
    val edits = mutableStateMapOf<String, String>()

    /** Keeps [text] in place of [before]. One that was put back as it was is no change, and must not hide a newer one later. */
    fun edit(key: String, text: String, before: String) { if (text == before) edits.remove(key) else edits[key] = text }

    private val _drafts = MutableStateFlow<Map<String, ReviewDraft>?>(null)

    /** Reviews being written, by pull request. Null until they have been read from the disk. */
    val drafts: StateFlow<Map<String, ReviewDraft>?> = _drafts.asStateFlow()
    private val _draftError = MutableStateFlow<Int?>(null)

    /** The sentence that says what went wrong with the drafts, as a resource. */
    val draftError: StateFlow<Int?> = _draftError.asStateFlow()

    init {
        graph.scope.launch(Dispatchers.IO) {
            val saved = (graph.vault.await(EditsName, texts) as? Kept.Some)?.value.orEmpty()
            // What was written until now is newer. The page that asked for this store first may still be composing, and what another thread
            // puts in before that is done is gone with it. The main thread comes to it only afterwards.
            withContext(Dispatchers.Main) { saved.forEach { (key, text) -> edits.putIfAbsent(key, text) } }
            snapshotFlow { edits.toMap() }.since(saved).debounce(200).collect { graph.vault.save(EditsName, texts) { edits.toMap() } }
        }
        graph.scope.launch(Dispatchers.IO) {
            val first = graph.vault.look(FileName, serializer)
            if (first is Kept.Unread || first is Kept.Lost) _draftError.value = R.string.review_drafts_unreadable
            val saved = (first as? Kept.Some)?.value.orEmpty()
            _drafts.update { saved + it.orEmpty() }
            // What is written from now on is newer, and the saved drafts join it when they can be read. Until then the vault takes no write over them.
            if (first is Kept.Unread) launch {
                val late = (graph.vault.await(FileName, serializer) as? Kept.Some)?.value.orEmpty()
                _draftError.value = null
                _drafts.update { late + it.orEmpty() }
            }
            _drafts.since(saved).debounce(200).collect { all ->
                runCatching { graph.vault.write(FileName, serializer, all.orEmpty().filterValues { !it.empty }) }
                    .onSuccess { _draftError.value = null }
                    .onFailure { _draftError.value = R.string.review_drafts_unsaved }
            }
        }
    }

    fun editDraft(key: String, change: (ReviewDraft) -> ReviewDraft) = _drafts.update { all -> all.orEmpty() + (key to change(all?.get(key) ?: ReviewDraft())) }
    fun draft(key: String) = drafts.map { it?.get(key) ?: ReviewDraft() }

    companion object {
        private const val FileName = "review-drafts"
        private const val EditsName = "review-edits"
        private val texts = MapSerializer(String.serializer(), String.serializer())
        private val serializer = MapSerializer(String.serializer(), ReviewDraft.serializer())
        fun key(environmentId: String, ref: PullRef) = "$environmentId ${ref.host.orEmpty().lowercase()} ${ref.repository.lowercase()} ${ref.number}"

        @Volatile private var shared: ReviewStore? = null
        /** The store, once some screen of this area has been opened. */
        val current: ReviewStore? get() = shared

        fun of(graph: Graph): ReviewStore = graph.kept(ReviewStore::class.java) { ReviewStore(graph).also { if (!graph.examples) shared = it } }
    }
}

@Composable
fun review(): ReviewStore = ReviewStore.of(LocalGraph.current)
