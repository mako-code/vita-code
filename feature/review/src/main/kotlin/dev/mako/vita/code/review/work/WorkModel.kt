package dev.mako.vita.code.review.work

import androidx.annotation.OptIn
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.coerceAtLeast
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.ReviewPrefs
import dev.mako.vita.code.review.ReviewStore
import dev.mako.vita.code.review.ask
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.has
import dev.mako.vita.code.review.of
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.pull.runCatchingStream
import dev.mako.vita.code.review.review
import dev.mako.vita.code.review.said
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.WhileSeen
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.kind
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.review.ChangePrint
import dev.mako.vita.protocol.review.DiffFile
import dev.mako.vita.protocol.review.FileChange
import dev.mako.vita.protocol.review.FileNotice
import dev.mako.vita.protocol.review.ParsedPatch
import dev.mako.vita.protocol.review.SinceRead
import dev.mako.vita.protocol.review.Turn
import dev.mako.vita.protocol.review.TurnDiff
import dev.mako.vita.protocol.review.WorkFile
import dev.mako.vita.protocol.review.WorkPreview
import dev.mako.vita.protocol.review.WorkSource
import dev.mako.vita.protocol.review.changePrints
import dev.mako.vita.protocol.review.fileGroup
import dev.mako.vita.protocol.review.isTestFile
import dev.mako.vita.protocol.review.parsePatch
import dev.mako.vita.protocol.review.patchInput
import dev.mako.vita.protocol.review.previewInput
import dev.mako.vita.protocol.review.turnThatChanged
import dev.mako.vita.protocol.review.turns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

const val Branch = "git:branch-range"
const val Uncommitted = "git:working-tree"
private val String.kind get() = removePrefix("git:")
private val String.turn get() = removePrefix("turn:").toIntOrNull()

/** What one source shows, and what is still missing from it. */
@Stable
class WorkDiff {
    var patch by mutableStateOf<ParsedPatch?>(null)
    var source by mutableStateOf<WorkSource?>(null)

    /** Names the exact state of the working copy that is on screen. */
    var version by mutableStateOf("")

    /** What the change of each file is now, by path, to tell whether it is still the one somebody read. */
    internal var prints by mutableStateOf<Map<String, ChangePrint>>(emptyMap())
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)

    /** The computer has said all there is. Until then nothing in [patch] does not mean that nothing changed. */
    internal var settled by mutableStateOf(false)

    /** Something changed while it was being read, so what comes may be from before. */
    internal var again = false

    /** Patches that come file by file because the whole is too large to send. */
    val lazy get() = source?.let { it.truncated && it.files != null } == true
    internal val waiting: Set<String> get() = if (lazy) patch?.files.orEmpty().filter { it.notice == FileNotice.Loading }.mapTo(HashSet()) { it.path } else emptySet()
    internal val asked = HashSet<String>()
}

/** The changes a thread made: per turn, on its branch, and not yet committed. */
@OptIn(FlowPreview::class)
@Stable
class WorkModel(val environmentId: String, val threadId: String, private val store: ReviewStore, private val prefs: Prefs, private val scope: CoroutineScope) {
    private var connection: EnvironmentConnection? = null
    var online by mutableStateOf(false)
        private set
    var mayRead by mutableStateOf(true)
        private set
    var cwd by mutableStateOf<String?>(null)
        private set
    /** The branch the thread works on, as its computer names it. */
    var branch by mutableStateOf<String?>(null)
        private set
    var turns by mutableStateOf<List<Turn>?>(null)
        private set
    private val diffs = mutableStateMapOf<String, WorkDiff>()
    private val memory = "$environmentId/$threadId"
    private var picked by mutableStateOf(store.sources[memory])
    var hideTests by mutableStateOf(false)
        internal set
    var hideRead by mutableStateOf(false)
        internal set

    /** Files that were ticked off just now. They stay in sight, or the next one would jump under the finger. */
    private val kept = mutableStateMapOf<String, Boolean>()

    /** One repository of a turn that changed several, or null for all. */
    var repository by mutableStateOf<String?>(null)

    /** A file someone came for is shown, whatever else is hidden. */
    var wanted by mutableStateOf<String?>(null)
    private val patches = Semaphore(4)

    // What the page shows and loads hangs on the next three. They are read as they are and not as derived states: when the page is measured
    // between two pictures, as under a finger or with TalkBack, Compose can take a new derived value for one that is on screen already.

    /** Every source there is to choose from. Git ones need permission to read files. */
    val sources: List<Pair<String, String>> get() = buildList {
        if (mayRead && cwd != null) {
            add(Branch to say(R.string.review_source_branch))
            add(Uncommitted to say(R.string.review_source_uncommitted))
        }
        turns.orEmpty().forEachIndexed { index, turn -> add("turn:${turn.number}" to if (index == 0) say(R.string.review_turn_latest) else say(R.string.review_turn, turn.number)) }
    }
    val selected: String? get() {
        val known = sources.map { it.first }
        return picked?.takeIf { it in known } ?: when (prefs[ReviewPrefs.reviewSource]) {
            "working-tree" -> Uncommitted.takeIf { it in known }
            "latest-turn" -> known.firstOrNull { it.startsWith("turn:") }
            else -> Branch.takeIf { it in known }
        } ?: known.firstOrNull()
    }
    /** The source on screen as an agent knows it. "Latest" would soon be another one. */
    internal val sourceName: String get() = selected?.let { id -> id.turn?.let { say(R.string.review_turn, it) } ?: sources.find { it.first == id }?.second }.orEmpty()

    /** [file] with all of its change. Where only spaces moved, the page may leave that out. */
    internal suspend fun wholeChange(file: DiffFile): DiffFile? {
        val number = selected?.turn
        val connection = connection
        if (number == null || !ignoreWhitespace || connection == null) return file
        val answer = turnDiff(connection, number, ignoreSpace = false)
        return withContext(Dispatchers.Default) { WireJson.decodeFromJsonElement(TurnDiff.serializer(), answer).parsed().files.find { it.path == file.path } }
    }

    var ignoreWhitespace by mutableStateOf(prefs[ReviewPrefs.ignoreWhitespace])
        private set

    fun ignoreWhitespace(on: Boolean) {
        if (ignoreWhitespace == on) return
        kept.clear()
        ignoreWhitespace = on
        prefs[ReviewPrefs.ignoreWhitespace] = on
    }

    // Only checkpoint RPCs support this flag. In-flight answers, cached patches, reading
    // positions and reviewed files must remain attached to their own version of a turn.
    private fun viewOf(id: String) = if (ignoreWhitespace && id.turn != null) "$id:no-space" else id
    internal val viewKey: String? get() = selected?.let { viewOf(it) }
    val diff: WorkDiff? get() = viewKey?.let { diffs[it] }
    val turn: Turn? by derivedStateOf { selected?.turn?.let { number -> turns?.find { it.number == number } } }
    val all: List<DiffFile> by derivedStateOf {
        val files = diff?.patch?.files.orEmpty()
        val chosen = repository ?: return@derivedStateOf files
        val folders = turn?.repositories.orEmpty().mapNotNull { it.relativePath }
        files.filter { file -> (folders.filter { file.path.startsWith("$it/") }.maxByOrNull { it.length }.orEmpty()) == chosen }
    }
    private val tests: Set<String> by derivedStateOf { all.mapNotNullTo(HashSet()) { file -> file.path.takeIf(::isTestFile) } }
    private fun hidesTest(path: String) = hideTests && path != wanted && path in tests
    private fun hidesRead(path: String) = hideRead && path != wanted && path !in kept && viewed(path)
    val anyTests: Boolean get() = tests.isNotEmpty()
    val anyRead: Boolean by derivedStateOf { all.any { viewed(it.path) } }
    val files: List<DiffFile> by derivedStateOf { if (hideTests || hideRead) all.filter { !hidesTest(it.path) && !hidesRead(it.path) } else all }
    val hiddenTests: Int by derivedStateOf { all.count { hidesTest(it.path) } }
    val hiddenRead: Int by derivedStateOf { all.count { !hidesTest(it.path) && hidesRead(it.path) } }

    // Both choices hold for pull requests too.
    fun hideTests(on: Boolean) { wanted = null; prefs[ReviewPrefs.hideTests] = on }
    fun hideRead(on: Boolean) { wanted = null; kept.clear(); prefs[ReviewPrefs.hideViewed] = on }

    /** The latest turn is being read, and not only until the git sources are known. */
    internal val reading: Boolean by derivedStateOf { picked == null && selected?.turn != null && diff?.patch != null && (!mayRead || prefs[ReviewPrefs.reviewSource] == "latest-turn") }

    /** Stays with what is shown when the agent goes on. It is not what the thread opens with next time. */
    internal fun stay() { if (picked == null) picked = selected }

    /** What became of the files that were ticked off. */
    private val since: Map<String, SinceRead> by derivedStateOf {
        val id = viewKey
        val held = diff
        if (id == null || held == null) return@derivedStateOf emptyMap()
        val loading = held.waiting
        store.read.of(environmentId, threadId, id).mapValues { (path, read) -> held.prints[path]?.let { read.since(it, path in loading) } ?: SinceRead.Same }
    }
    fun viewed(path: String) = since[path].let { it == SinceRead.Same || it == SinceRead.Unsure }

    /** It was ticked off, and the agent has changed it again. */
    fun changedSince(path: String) = since[path] == SinceRead.Changed

    /** Files that were ticked off and whose lines have to come first to say whether they are still the same. */
    internal val unsure: List<String> by derivedStateOf { since.filterValues { it == SinceRead.Unsure }.keys.toList() }

    fun tick(path: String, on: Boolean) {
        val id = viewKey ?: return
        kept[path] = true
        store.read.put(environmentId, threadId, id, store.read.of(environmentId, threadId, id).let { if (on) it + (path to (diff?.prints?.get(path) ?: ChangePrint())) else it - path })
    }

    /** The same change can get another print, as when it is committed. From then on it is known by both. */
    private fun renew(id: String, held: WorkDiff) {
        val before = store.read.of(environmentId, threadId, id).ifEmpty { return }
        val loading = held.waiting
        val next = before.mapValues { (path, read) -> held.prints[path]?.takeIf { read.since(it, path in loading) == SinceRead.Same }?.let(read::renewed) ?: read }
        if (next != before) store.read.put(environmentId, threadId, id, next)
    }

    fun select(id: String) {
        picked = id
        repository = null
        kept.clear()
        store.sources[memory] = id
        when {
            id == Branch -> prefs[ReviewPrefs.reviewSource] = "branch-range"
            id == Uncommitted -> prefs[ReviewPrefs.reviewSource] = "working-tree"
            id == "turn:${turns?.firstOrNull()?.number}" -> prefs[ReviewPrefs.reviewSource] = "latest-turn"
        }
    }

    internal suspend fun follow(connection: EnvironmentConnection, path: String?, runId: String? = null) = kotlinx.coroutines.coroutineScope {
        this@WorkModel.connection = connection
        launch { connection.scopes.collect { mayRead = it?.contains(Scope.FilesystemRead.wire) ?: true } }
        launch {
            combine(connection.shell, connection.link) { shell, link -> shell to link }.collect { (shell, link) ->
                val thread = shell.threads[threadId]
                cwd = thread?.worktreePath ?: thread?.projectId?.let { shell.projects[it]?.workspaceRoot }
                branch = thread?.branch
                online = link == Link.Online
            }
        }
        launch {
            // Out of reach nothing is known yet, which is not the same as no turns.
            connection.thread(threadId).filter { it.sequence >= 0 }.map { state -> state.checkpoints to state.checkpointScopes }.distinctUntilChanged().collect { (points, scopes) ->
                val next = withContext(Dispatchers.Default) { turns(points, scopes) }
                val first = turns == null
                // Of a long thread only the last turns come when it is followed anew. Those before them are still there.
                turns = next + turns.orEmpty().filter { old -> next.isNotEmpty() && old.number < next.last().number }
                // What was asked for is shown now, and is not what this thread opens with next time.
                if (first && runId != null) next.find { it.runId == runId }?.let { picked = "turn:${it.number}" }
                if (first && path != null) turnThatChanged(next, path)?.let { (turn, found) ->
                    picked = "turn:${turn.number}"
                    wanted = found
                }
            }
            if (turns == null) turns = emptyList()
        }
    }

    /** The folder and how its working copy was when it was last compared. */
    private var compared: Pair<String, String>? = null

    /** A change to the working copy makes the comparisons with it old, also one that came while nobody looked. */
    internal suspend fun watch(connection: EnvironmentConnection, folder: String) = runCatchingStream {
        try {
            connection.follow("subscribeVcsStatus", buildJsonObject { put("cwd", folder) }).mapNotNull { it.obj()?.get("local")?.toString() }.distinctUntilChanged()
                .onEach { if (compared?.first != folder) compared = folder to it }.debounce(350).collect { now ->
                    if (compared == folder to now) return@collect
                    compared = folder to now
                    listOf(Branch, Uncommitted).forEach { if (it == selected) load(it) else diffs.remove(it) }
                }
        } finally {
            // Left before anything was known of it, so whatever it is next time may be new.
            if (compared?.first != folder) compared = folder to ""
        }
    }

    /** This phone has written to a file itself, so nobody needs to wait for the computer to notice. */
    internal suspend fun wrote() = withContext(Dispatchers.Main) {
        listOf(Branch, Uncommitted).forEach { if (it == selected) load(it, force = true) else diffs.remove(it) }
    }

    fun load(id: String, force: Boolean = false) {
        val connection = connection ?: return
        val folder = cwd
        val key = viewOf(id)
        val held = diffs.getOrPut(key) { WorkDiff() }
        if (held.loading && !force) { held.again = true; return }
        held.again = false
        held.loading = true
        scope.launch {
            try {
                val number = id.turn
                if (number != null) loadTurn(connection, held, key, number, ignoreSpace = key != id) else if (folder != null) loadGit(connection, held, id, folder)
                held.settled = true
                held.error = null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                held.error = error.said()
            } finally {
                held.loading = false
            }
            if (held.again && key == viewKey) load(id)
        }
    }

    internal suspend fun restore(id: String) {
        // Or what was read would fold under the eyes of whoever comes back.
        store.read.await()
        val key = viewOf(id)
        val held = diffs.getOrPut(key) { WorkDiff() }
        if (held.patch != null) return
        val saved = store.cache.read(cacheKey(key)) ?: return
        withContext(Dispatchers.Default) {
            runCatching {
                val (patch, source) = if (id.turn != null) WireJson.decodeFromJsonElement(TurnDiff.serializer(), saved).parsed() to null else WireJson.decodeFromJsonElement(WorkSource.serializer(), saved).let { patchOf(it) to it }
                Read(patch, source, source?.diffHash ?: saved.hashCode().toString())
            }.getOrNull()
        }?.let { if (held.patch == null) show(key, held, it) }
    }

    private fun cacheKey(id: String) = "$environmentId\nreview\n$threadId\n$id"

    private suspend fun turnDiff(connection: EnvironmentConnection, number: Int, ignoreSpace: Boolean) =
        connection.call(if (number <= 1) "orchestration.getFullThreadDiff" else "orchestration.getTurnDiff", buildJsonObject {
            put("threadId", threadId)
            if (number > 1) put("fromTurnCount", number - 1)
            put("toTurnCount", number)
            put("ignoreWhitespace", ignoreSpace)
        })

    private suspend fun loadTurn(connection: EnvironmentConnection, held: WorkDiff, id: String, number: Int, ignoreSpace: Boolean) {
        val answer = turnDiff(connection, number, ignoreSpace)
        show(id, held, withContext(Dispatchers.Default) { Read(WireJson.decodeFromJsonElement(TurnDiff.serializer(), answer).parsed(), null, answer.hashCode().toString()) })
        store.cache.write(cacheKey(id), answer)
    }

    private suspend fun loadGit(connection: EnvironmentConnection, held: WorkDiff, id: String, folder: String) {
        val first = held.patch == null
        var preview = connection.ask("review.getDiffPreview", previewInput(folder, id.kind, "trackedOnly" to if (first) JsonPrimitive(true) else null), WorkPreview.serializer())
        if (preview.incomplete) {
            // Tracked files are ready first. Looking for untracked ones can take a while.
            held.settled = false
            take(held, preview, id)
            val token = preview.completionToken
            val rest = connection.ask("review.getDiffPreview", previewInput(folder, id.kind, "completionToken" to token?.let(::JsonPrimitive), "completionDelta" to if (token != null) JsonPrimitive(true) else null), WorkPreview.serializer())
            preview = if (token != null) preview.completedBy(rest) else rest
        }
        val source = take(held, preview, id)
        if (source != null) store.cache.write(cacheKey(id), WireJson.encodeToJsonElement(WorkSource.serializer(), source))
    }

    private suspend fun take(held: WorkDiff, preview: WorkPreview, id: String): WorkSource? {
        val source = preview.sources.find { it.kind == id.kind }
        val patch = withContext(Dispatchers.Default) { source?.let(::patchOf) ?: ParsedPatch.Empty }
        // Patches read before stay when their file has not changed since.
        val before = held.source?.files.orEmpty().associate { it.path to it.fingerprint }
        val same = source?.files.orEmpty().filter { it.fingerprint != null && before[it.path] == it.fingerprint }.mapTo(HashSet()) { it.path }
        val kept = held.patch?.files.orEmpty().filter { it.path in same && it.lines.isNotEmpty() }.associateBy { it.path }
        val read = withContext(Dispatchers.Default) { Read(if (kept.isEmpty() || source?.truncated != true) patch else patch.with(patch.files.map { kept[it.path] ?: it }), source, source?.diffHash.orEmpty()) }
        held.asked.retainAll(kept.keys)
        show(id, held, read)
        return source
    }

    /** A source as it was read. Made away from the main thread, since it goes through every line. */
    private class Read(val patch: ParsedPatch, val source: WorkSource?, val version: String) {
        val prints = changePrints(patch.files, source, version)
    }

    private fun show(id: String, held: WorkDiff, read: Read) {
        // Of a change that came without its lines the version may not say which file moved on.
        val moved = read.source?.truncated == true && held.source?.files != read.source.files
        held.source = read.source
        if (held.version != read.version || held.patch == null || moved) {
            held.patch = read.patch
            held.version = read.version
            held.prints = read.prints
        } else {
            // The patches that are there already stay, and so does what is known of their lines.
            held.prints = read.prints.mapValues { (path, now) -> now.copy(content = now.content ?: held.prints[path]?.content) }
        }
        renew(id, held)
    }

    private fun patchOf(source: WorkSource): ParsedPatch {
        val stats = source.files ?: return parsePatch(source.diff)
        if (source.truncated) return ParsedPatch(stats.map { placeholder(it, FileNotice.Loading) })
        val patch = parsePatch(source.diff)
        val counts = stats.associateBy { it.path }
        return if (patch.files.isEmpty()) patch else patch.with(patch.files.map { file -> counts[file.path]?.let { file.with(it.additions.toInt(), it.deletions.toInt()) } ?: file })
    }

    private fun placeholder(file: WorkFile, notice: FileNotice, actionable: Boolean = false) =
        DiffFile.placeholder(file.path, file.previousPath, FileChange.of(file.changeType), file.additions.toInt(), file.deletions.toInt(), notice, actionable)

    /** Reads the patches of files that come into view, and of those the reader will reach next. */
    fun need(paths: List<String>, retry: Boolean = false) {
        val id = selected ?: return
        val held = diff ?: return
        val source = held.source ?: return
        val connection = connection ?: return
        val folder = cwd ?: return
        if (!held.lazy || !online) return
        if (retry) held.asked.removeAll(paths.toSet())
        val stats = source.files.orEmpty().associateBy { it.path }
        val missing = paths.mapNotNull(stats::get).filter { it.path !in held.asked }
        if (missing.isEmpty()) return
        val grouped = connection.descriptor.value?.has("reviewFileGroups") == true
        // A rename takes Git longer, so it does not hold up the others.
        for (same in missing.groupBy { it.previousPath != null }.values) {
            var rest = same
            while (rest.isNotEmpty()) {
                val size = if (grouped) fileGroup(rest).coerceAtLeast(1) else 1
                val group = rest.take(size)
                rest = rest.drop(size)
                held.asked += group.map { it.path }
                scope.launch { patches.withPermit { read(connection, id, held, source, folder, group) } }
            }
        }
    }

    private suspend fun read(connection: EnvironmentConnection, id: String, held: WorkDiff, source: WorkSource, folder: String, group: List<WorkFile>) {
        var left = group
        try {
            while (left.isNotEmpty()) {
                val several = left.size > 1
                val answers = connection.ask("review.getDiffPreview", patchInput(folder, source, left, several), WorkPreview.serializer()).sources.filter { it.kind == source.kind }
                val (found, prints) = withContext(Dispatchers.Default) {
                    val found = left.mapNotNull { file ->
                        val answer = answers.find { it.files?.any { stat -> stat.path == file.path } == true } ?: answers.firstOrNull()?.takeIf { !several } ?: return@mapNotNull null
                        val parsed = parsePatch(answer.diff).files.let { files -> files.find { it.path == file.path } ?: files.singleOrNull() }
                        file.path to (parsed?.with(file.additions.toInt(), file.deletions.toInt(), notice = if (answer.truncated) FileNotice.Cut else null)
                            ?: placeholder(file, FileNotice.NoText))
                    }.toMap()
                    found to changePrints(found.values, source, source.diffHash)
                }
                if (held.source?.diffHash != source.diffHash) return
                held.patch = held.patch?.let { patch -> patch.with(patch.files.map { found[it.path] ?: it }) }
                held.prints += prints
                renew(id, held)
                val next = left.filter { it.path !in found }
                if (next.size == left.size) error("missing")
                left = next
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            val failed = left.mapTo(HashSet()) { it.path }
            held.patch = held.patch?.let { patch -> patch.with(patch.files.map { file -> if (file.path in failed) placeholder(left.first { it.path == file.path }, FileNotice.Failed, actionable = true) else file }) }
        }
    }
}

@Composable
fun rememberWork(environmentId: String, threadId: String, path: String?, runId: String? = null): WorkModel {
    val graph = LocalGraph.current
    val store = review()
    val scope = rememberCoroutineScope()
    val model = remember(environmentId, threadId) { WorkModel(environmentId, threadId, store, graph.prefs, scope) }
    val connection = dev.mako.vita.code.review.connection(environmentId)
    val hideTests by graph.prefs.state(ReviewPrefs.hideTests)
    val hideRead by graph.prefs.state(ReviewPrefs.hideViewed)
    LaunchedEffect(hideTests, hideRead) { model.hideTests = hideTests; model.hideRead = hideRead }
    // An agent that works changes its files all the time. Whoever comes back to the page has what is new then.
    val seen = LocalOnTop.current
    WhileSeen(model, connection, seen) { if (seen && connection != null) model.follow(connection, path, runId) }
    WhileSeen(model, connection, seen, model.cwd) { model.cwd?.let { folder -> if (seen && connection != null) model.watch(connection, folder) } }
    val selected = model.selected
    LaunchedEffect(model, selected, model.viewKey, model.online, model.cwd) {
        if (selected == null) return@LaunchedEffect
        model.restore(selected)
        if (model.online) model.load(selected)
    }
    LaunchedEffect(model, model.reading) { if (model.reading) model.stay() }
    // Also those that are folded or hidden, which nobody would come to otherwise. A newer state asks anew, since answers to the one before are dropped.
    LaunchedEffect(model, model.unsure, model.online, model.diff?.source) { model.need(model.unsure) }
    return model
}
