package dev.mako.vita.code.review.pull

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.review.AnswerCache
import dev.mako.vita.code.review.LineCounts
import dev.mako.vita.code.review.Links
import dev.mako.vita.code.review.PathText
import dev.mako.vita.code.review.QuietAction
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.ReviewPrefs
import dev.mako.vita.code.review.SectionName
import dev.mako.vita.code.review.ShareBar
import dev.mako.vita.code.review.Tick
import dev.mako.vita.code.review.Trouble
import dev.mako.vita.code.review.ask
import dev.mako.vita.code.review.attempt
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.grouped
import dev.mako.vita.code.review.headline
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.placeOf
import dev.mako.vita.code.review.rememberAnswer
import dev.mako.vita.code.review.rememberSpot
import dev.mako.vita.code.review.request
import dev.mako.vita.code.review.review
import dev.mako.vita.code.review.said
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayCount
import dev.mako.vita.code.review.spot
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.WithoutRowLines
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.layoutWider
import dev.mako.vita.code.ui.listCard
import dev.mako.vita.code.ui.menu.Copying
import dev.mako.vita.code.ui.menu.FileActs
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.LocalOrigin
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.fileMenu
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.review.ChangeBreakdown
import dev.mako.vita.protocol.review.DiffFile
import dev.mako.vita.protocol.review.DiffPage
import dev.mako.vita.protocol.review.FileChange
import dev.mako.vita.protocol.review.FileContents
import dev.mako.vita.protocol.review.FileKind
import dev.mako.vita.protocol.review.FileNotice
import dev.mako.vita.protocol.review.FilesViewed
import dev.mako.vita.protocol.review.PullRef
import dev.mako.vita.protocol.review.isTestFile
import dev.mako.vita.protocol.review.parsePatch
import dev.mako.vita.protocol.review.reviewOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

/** Which files of a pull request were read, wherever that was ticked. */
@Stable
class FileMarks {
    /** What the server says was ticked, and what was ticked here since. */
    val served = mutableStateMapOf<String, Boolean>()
    val ticked = mutableStateMapOf<String, Boolean>()

    /** Files whose ticks are on their way. One request at a time goes out for each, so that the last touch is the last to arrive. */
    internal val sending = HashSet<String>()
}

/** The changed files of a pull request or of one of its commits, page by page, and which were ticked off. */
@Stable
class PullFiles(
    private val environmentId: String,
    private val ref: PullRef,
    val commit: String?,
    private val cache: AnswerCache,
    private val prefs: Prefs,
    private val navigator: Navigator,
    private val scope: CoroutineScope,
    private val marks: FileMarks,
    private val lasting: CoroutineScope,
) {
    private class Page(val cursor: String?, val raw: DiffPage, val files: List<DiffFile>, val partial: Boolean)

    private var connection: EnvironmentConnection? = null
    private var online = false
    private var mayWrite = false
    private var pages by mutableStateOf<List<Page>>(emptyList())
    private var ordered by mutableStateOf<List<DiffFile>>(emptyList())
    private val singles = mutableStateMapOf<String, DiffFile>()
    private var job: Job? = null

    /** The page whose arrival is being waited for. */
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private val served = marks.served
    private val ticked = marks.ticked

    /** The pages come from the computer itself and not from what this phone has kept. */
    internal var live by mutableStateOf(false)
        private set

    /** The version the computer named when the pages on screen were asked for. A diff does not say itself which one it is of. */
    internal var head by mutableStateOf<String?>(null)
        private set
    private var known: String? = null
    private var asking: String? = null

    /** Files that stay in sight although a filter would hide them, because the reader just used them. */
    private val kept = mutableStateMapOf<String, Boolean>()
    var hideTests by mutableStateOf(false)
        internal set
    var hideViewed by mutableStateOf(false)
        internal set

    val loaded: Boolean get() = pages.isNotEmpty()
    private val nextCursor: String? by derivedStateOf { pages.lastOrNull()?.raw?.nextCursor }
    val more: Boolean get() = nextCursor != null

    /** Do not continue from a saved copy while its first page is still being checked. */
    internal val readyCursor: String? get() = if (live && !loading && error == null) nextCursor else null
    val partial: Boolean by derivedStateOf { pages.any { it.partial } }
    val all: List<DiffFile> by derivedStateOf { ordered.map { singles[it.path] ?: it } }
    val hiddenTests: Int by derivedStateOf { if (hideTests) all.count { isTestFile(it.path) && it.path !in kept } else 0 }
    val hiddenViewed: Int by derivedStateOf { if (hideViewed) all.count { viewed(it.path) && it.path !in kept && !(hideTests && isTestFile(it.path)) } else 0 }
    /** The lines of the file that changed most, which all others are measured by. */
    val largest: Int by derivedStateOf { all.maxOfOrNull { it.additions + it.deletions } ?: 0 }

    /** Names that more than one file has, which only their folders tell apart. */
    private val twins: Set<String> by derivedStateOf { all.groupingBy { it.path.substringAfterLast('/') }.eachCount().filterValues { it > 1 }.keys }

    /** Where a file lies and what became of it, as far as its row has to say so. */
    fun aside(file: DiffFile): String? = listOfNotNull(
        when (file.change) {
            FileChange.Added -> say(R.string.review_file_new)
            FileChange.Deleted -> say(R.string.review_file_deleted)
            FileChange.Renamed, FileChange.RenamedAndChanged -> say(R.string.review_file_was, file.previousPath.orEmpty().substringAfterLast('/'))
            FileChange.Modified -> null
        },
        file.path.substringBeforeLast('/', "").takeIf { it.isNotEmpty() && file.path.substringAfterLast('/') in twins },
    ).joinToString("  ·  ").ifEmpty { null }

    val shown: List<DiffFile> by derivedStateOf {
        if (!hideTests && !hideViewed) all else all.filter { it.path in kept || !((hideTests && isTestFile(it.path)) || (hideViewed && viewed(it.path))) }
    }

    fun viewed(path: String): Boolean = ticked[path] ?: served[path] ?: false
    fun keep(path: String) { kept[path] = true }

    internal fun reach(connection: EnvironmentConnection?, online: Boolean, mayWrite: Boolean) {
        val back = online && !this.online
        this.connection = connection
        this.online = online
        this.mayWrite = mayWrite
        if (back) {
            if (!live || error != null) load(null)
            readViewed()
        }
    }

    /** The computer, or what was kept of its last answer, names the version the pull request is at. */
    internal fun named(head: String?) {
        if (head == null) return
        known = head
        if (asking == null) asking = head
        if (live && this.head == null) this.head = head
    }

    /** Reads the pages again when they were asked for before the pull request came to be at [head]. The computer may have kept older ones for a while. */
    internal fun follow(head: String) {
        if (commit == null && live && this.head != null && this.head != head && !loading && error == null) load(null, all = true)
    }

    internal suspend fun restore() {
        val saved = cache.read(key(null)) ?: return
        val page = withContext(Dispatchers.Default) { runCatching { read(null, WireJson.decodeFromJsonElement(DiffPage.serializer(), saved)) }.getOrNull() } ?: return
        if (pages.isEmpty()) take(null, page, restoring = true)
    }

    private fun key(cursor: String?) = "$environmentId\ndiff\n${ref.json()}\n$commit\n$cursor"

    private fun read(cursor: String?, page: DiffPage): Page {
        val patch = parsePatch(page.patch)
        val left = page.omittedFileStats.orEmpty().associateBy { it.path }
        val readable = page.withheldFilesReadable == true || pages.firstOrNull()?.raw?.withheldFilesReadable == true
        val files = patch.files.map { file ->
            val stat = left[file.path] ?: return@map file
            val empty = file.lines.isEmpty()
            file.with(
                stat.additions.toInt(), stat.deletions.toInt(), withheld = empty, actionable = empty && readable,
                notice = if (!empty) null else if (readable) FileNotice.Large else FileNotice.TooLarge,
            )
        }
        return Page(cursor, page, files, page.truncated || patch.raw != null || patch.notice != null)
    }

    private suspend fun take(cursor: String?, page: Page, restoring: Boolean = false) {
        val at = pages.indexOfFirst { it.cursor == cursor }
        if (at >= 0 && pages[at].raw == page.raw) return
        // A page that changed ends the ones after it. They belong to an older state of the branch.
        val before = if (at >= 0) pages.take(at) else pages
        // Stop at a repeated cursor. Otherwise a short or filtered page could ask for itself forever.
        val after = page.raw.nextCursor
        val last = if (after != null && (after == cursor || before.any { it.cursor == after }))
            Page(cursor, page.raw.copy(nextCursor = null), page.files, partial = true) else page
        val updated = before + last
        // A push between two pages moves files from one to the next. The one that is being read stays.
        val files = withContext(Dispatchers.Default) { reviewOrder(updated.flatMap { it.files }.distinctBy { it.path to it.change }) }
        // A fresh answer may have arrived while the saved changes were being sorted.
        if (restoring && pages.isNotEmpty()) return
        ordered = files
        if (at >= 0) singles.clear()
        pages = updated
    }

    /** Reads the page at [cursor], the first one when null, and on request [all] that are there after it as well. */
    fun load(cursor: String?, all: Boolean = false) {
        val machine = connection ?: return
        if (job?.isActive == true || !online) return
        if (cursor == null) asking = known
        job = scope.launch {
            loading = true
            error = null
            try {
                var next = cursor
                do {
                    val at = next
                    val raw = withTimeout(60_000) {
                        machine.post("/api/pull-requests/diff", ref.json("cursor" to at?.let(::JsonPrimitive), "commit" to commit?.let(::JsonPrimitive)))
                    }
                    val page = withContext(Dispatchers.Default) { read(at, WireJson.decodeFromJsonElement(DiffPage.serializer(), raw)) }
                    take(at, page)
                    if (at == null) {
                        live = true
                        head = asking
                        cache.write(key(null), raw)
                    }
                    // A push may leave one page as it was and change the one after it.
                    next = pages.getOrNull(pages.indexOfFirst { it.cursor == at } + 1)?.cursor
                } while (all && next != null)
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                error = say(R.string.review_patch_slow)
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                error = failure.said()
            } finally {
                // One that gave way to the next must not end the wait for that.
                if (isActive) loading = false
            }
        }
    }

    fun loadMore() {
        readyCursor?.let(::load)
    }

    fun retry() = load(if (!live) null else nextCursor)

    /** Reads everything again, and says whether that has begun. */
    fun reload(): Boolean {
        job?.cancel()
        job = null
        loading = false
        load(null, all = true)
        readViewed()
        return job != null
    }

    /** Reads one file that was left out for its size. */
    fun loadSingle(file: DiffFile) {
        val machine = connection ?: return
        keep(file.path)
        singles[file.path] = file.with(notice = FileNotice.Loading, actionable = false)
        scope.launch {
            singles[file.path] = try {
                val raw = machine.post("/api/pull-requests/diff", ref.json("commit" to commit?.let(::JsonPrimitive), "path" to JsonPrimitive(file.path)))
                withContext(Dispatchers.Default) { parsePatch(WireJson.decodeFromJsonElement(DiffPage.serializer(), raw).patch).files.firstOrNull { it.lines.isNotEmpty() } }
                    ?: file.with(notice = FileNotice.NoText, actionable = false)
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                file.with(notice = FileNotice.Failed, actionable = true)
            }
        }
    }

    /** Both versions of a file, so that colors are right from its first line on. */
    suspend fun contents(file: DiffFile): FileContents? {
        val machine = connection ?: return null
        if (!online || file.withheld || file.lines.isEmpty()) return null
        return machine.ask("pullRequests.diffFileContents", ref.json(
            "commit" to commit?.let(::JsonPrimitive), "changeType" to JsonPrimitive(file.change.wire),
            "oldPath" to JsonPrimitive(file.previousPath ?: file.path), "newPath" to JsonPrimitive(file.path),
        ), FileContents.serializer())
    }

    private fun readViewed() {
        val machine = connection ?: return
        if (commit != null || !online) return
        scope.launch {
            attempt {
                val answer = machine.ask("pullRequests.filesViewed", ref.json(), FilesViewed.serializer())
                served.clear()
                answer.files.forEach { served[it.path] = it.state == "viewed" }
                ticked.keys.toList().forEach { if (it !in marks.sending && served[it] == ticked[it]) ticked.remove(it) }
            }
        }
    }

    /** Ticks a file off or takes that back, and answers whether it may be done at all. What goes wrong is said in passing. */
    fun tick(path: String, on: Boolean): Boolean {
        keep(path)
        val machine = connection
        // A single commit has no ticks of its own on any host.
        if (commit != null) {
            ticked[path] = on
            return true
        }
        if (machine == null || !online || !mayWrite) {
            navigator.toast(say(if (machine == null || !online) R.string.review_connect_to_tick else R.string.review_may_not_tick))
            return false
        }
        ticked[path] = on
        // The request that is out sends this one after it.
        if (!marks.sending.add(path)) return true
        // It is sent to its end, also when the page is left meanwhile.
        lasting.launch(Dispatchers.Main) {
            try {
                while (true) {
                    val wanted = ticked[path] ?: break
                    val problem = attempt {
                        machine.request("pullRequests.setFilesViewed", ref.json("files" to JsonArray(listOf(buildJsonObject { put("path", path); put("viewed", wanted) }))))
                    }
                    if (problem == null) served[path] = wanted
                    if (ticked[path] != wanted) continue
                    if (problem != null) navigator.toast(problem)
                    ticked.remove(path)
                    break
                }
            } finally {
                marks.sending -= path
            }
        }
        return true
    }

    fun setHideTests(on: Boolean) { kept.clear(); prefs[ReviewPrefs.hideTests] = on }
    fun setHideViewed(on: Boolean) { kept.clear(); prefs[ReviewPrefs.hideViewed] = on }
}

/** With [follow] the files are read again when the pull request moves on. Whoever reads their lines is asked first. */
@Composable
fun rememberPullFiles(model: PullModel, commit: String?, follow: Boolean = commit == null): PullFiles {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val store = review()
    val scope = rememberCoroutineScope()
    val files = remember(model.target, commit) { PullFiles(model.target.environmentId, model.ref, commit, store.cache, graph.prefs, navigator, scope, if (commit == null) store.marks(model.draftKey) else FileMarks(), graph.scope) }
    LaunchedEffect(files) { files.restore() }
    LaunchedEffect(files, model.pull?.headSha) { files.named(model.pull?.headSha) }
    LaunchedEffect(files, model.connection, model.online, model.writes) { files.reach(model.connection, model.online, model.writes) }
    val hideTests by graph.prefs.state(ReviewPrefs.hideTests)
    val hideViewed by graph.prefs.state(ReviewPrefs.hideViewed)
    LaunchedEffect(files, hideTests, hideViewed) {
        files.hideTests = hideTests
        files.hideViewed = hideViewed
    }
    val head = model.freshHead
    if (follow) LaunchedEffect(files, head, files.live, files.head, files.loading, files.error) { if (head != null) files.follow(head) }
    return files
}

/** The changed files, as the last part of the page. */
internal fun LazyListScope.pullFiles(model: PullModel, files: PullFiles) {
    item(key = "files-head", contentType = "files-head") {
        val done = files.all.count { files.viewed(it.path) }
        SectionName(say(R.string.review_files_title)) { if (done > 0) Text(sayCount(R.plurals.review_files_read, done), Vita.type.small, color = Vita.colors.faint) }
        Breakdown(model)
        HiddenFiles(files.hiddenTests, files.hiddenViewed, { files.setHideTests(false) }) { files.setHideViewed(false) }
    }
    fileRows(model, files)
}

private fun LazyListScope.fileRows(model: PullModel, files: PullFiles) {
    itemsIndexed(files.shown, key = { _, file -> "file:${file.path}:${file.change}" }, contentType = { _, _ -> "file" }) { index, file -> FileRow(model, files, file, Modifier.listCard(placeOf(index, files.shown.size), 32.dp, end = 32.dp)) }
    when {
        files.error != null -> item(key = "files-error") { Trouble(files.error!!) { files.retry() } }
        !files.loaded && model.online -> item(key = "files-loading") { PullSkeletons(4) }
        !files.loaded -> item(key = "files-offline") { Text(say(R.string.review_changes_not_saved), Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = Vita.colors.muted) }
        files.more -> item(key = "files-more") { QuietAction(if (files.loading) say(R.string.review_loading) else say(R.string.review_more_files), Modifier.padding(start = 12.dp), enabled = model.online && files.readyCursor != null) { files.loadMore() } }
    }
}

/** How many files a list leaves out, and the way back to them. */
@Composable
internal fun HiddenFiles(tests: Int, read: Int, onTests: () -> Unit, onRead: () -> Unit) = Column {
    if (tests > 0) QuietAction(sayCount(R.plurals.review_show_tests, tests), Modifier.padding(start = 12.dp), Vita.colors.muted, onClick = onTests)
    if (read > 0) QuietAction(sayCount(R.plurals.review_show_read, read), Modifier.padding(start = 12.dp), Vita.colors.muted, onClick = onRead)
}

/** How much of a change is logic, and how much of it is tests, build output and prose. */
@Composable
private fun Breakdown(model: PullModel) {
    val split = rememberAnswer(model.connection, "pullRequests.changeBreakdown", remember(model.target) { model.ref.json() }, ChangeBreakdown.serializer().nullable).value ?: return
    val parts = listOf(FileKind.Code to split.code, FileKind.Tests to split.tests, FileKind.Mocks to split.mocks, FileKind.Generated to split.generated, FileKind.Docs to split.docs).filter { it.second.additions + it.second.deletions > 0 }
    if (parts.size < 2) return
    Text(parts.joinToString("  ·  ") { (kind, lines) -> "${kind.label} ${grouped(lines.additions + lines.deletions)}" }, Vita.type.small, Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp), color = Vita.colors.muted)
}

/** The name of a file and its share of the change. Held, it tells its whole path and can be ticked off. */
@Composable
private fun FileRow(model: PullModel, files: PullFiles, file: DiffFile, modifier: Modifier) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val menus = LocalMenus.current
    val spot = rememberSpot()
    val origin = rememberOrigin()
    val done = files.viewed(file.path)
    val name = file.path.substringAfterLast('/')
    val aside = files.aside(file)
    fun open() { files.keep(file.path); navigator.open(model.diff(file.path), spot.bounds) }
    CompositionLocalProvider(LocalOrigin provides origin) {
        Row(
            modifier.fillMaxWidth().spot(spot).touchRow(onLongPress = { menus.open(changedMenu(files, file, context), origin) }) { open() }.menuOrigin(origin)
                .semantics(mergeDescendants = true) { if (done) stateDescription = sayCount(R.plurals.review_files_read, 1) }.heightIn(min = 48.dp).padding(horizontal = 32.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.weight(1f)) {
                PathText(name, Modifier.menuPart(OriginPart.Title), Vita.type.code.copy(fontSize = Vita.type.value.fontSize, lineHeight = Vita.type.value.lineHeight), if (done) Vita.colors.faint else Vita.colors.ink)
                if (aside != null) PathText(aside)
            }
            ShareBar(file.additions, file.deletions, files.largest)
        }
    }
}

private fun changedMenu(files: PullFiles, file: DiffFile, context: Context): Menu {
    // Touching it shows its changes, so the menu does not say that again.
    return fileMenu(
        MenuHead(file.path.substringAfterLast('/'), file.path.substringBeforeLast('/', "").ifEmpty { null }, aside = { LineCounts(file.additions, file.deletions) }),
        FileActs(read = files.viewed(file.path), onRead = { files.tick(file.path, it) }, copies = listOf(Copying.path(file.path) { Links.copy(context, file.path) })),
    )
}

/** The name first, its folder and what happened to it under that. */
@Composable
internal fun FileTitle(file: DiffFile, done: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PathText(file.path.substringAfterLast('/'), Modifier.weight(1f, fill = false), Vita.type.label, if (done) Vita.colors.muted else Vita.colors.ink)
        LineCounts(file.additions, file.deletions)
    }
    val folder = file.path.substringBeforeLast('/', "")
    val note = when (file.change) {
        FileChange.Added -> say(R.string.review_file_new)
        FileChange.Deleted -> say(R.string.review_file_deleted)
        FileChange.Renamed, FileChange.RenamedAndChanged -> file.previousPath.orEmpty().let { old -> say(R.string.review_file_was, if (old.substringBeforeLast('/', "") == folder) old.substringAfterLast('/') else old) }
        FileChange.Modified -> null
    }
    val under = (if (file.previousPath != null) listOfNotNull(note, folder.ifEmpty { null }) else listOfNotNull(folder.ifEmpty { null }, note)).joinToString("  ·  ")
    if (under.isNotEmpty()) PathText(under)
}

/** All files by folder, to jump to one while reading the diff. */
@Composable
internal fun FilesSheet(model: PullModel, files: PullFiles, close: () -> Unit, onPick: ((String) -> Unit)? = null) {
    val navigator = LocalNavigator.current
    var folded by remember { mutableStateOf(emptySet<String>()) }
    val groups = files.shown.groupBy { it.path.substringBeforeLast('/', "") }
    SheetBody(headline(R.plurals.review_changed_files, files.all.size, files.more)) {
        FileFilters(files.all.any { isTestFile(it.path) }, files.hideViewed || files.all.any { files.viewed(it.path) }, files.hideTests, files.hideViewed, { files.setHideTests(it) }) { files.setHideViewed(it) }
        LazyColumn(Modifier.weight(1f, fill = false)) {
            groups.forEach { (folder, inside) ->
                val open = folder !in folded
                item(key = "folder:$folder") {
                    WithoutRowLines { Row(Modifier.fillMaxWidth().touchRow(inset = 0.dp) { folded = if (open) folded + folder else folded - folder }.heightIn(min = 48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PathText(folder.ifEmpty { say(R.string.review_top_folder) }, Modifier.weight(1f))
                        if (!open) Text("${inside.size}", Vita.type.small, color = Vita.colors.faint)
                    } }
                }
                if (open) items(inside, key = { "file:${it.path}:${it.change}" }) { file ->
                    val done = files.viewed(file.path)
                    Row(Modifier.fillMaxWidth().touchRow(inset = 0.dp) { files.keep(file.path); close(); if (onPick != null) onPick(file.path) else navigator.open(model.diff(file.path)) }.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PathText(file.path.substringAfterLast('/'), Modifier.weight(1f), Vita.type.label, if (done) Vita.colors.muted else Vita.colors.ink)
                        LineCounts(file.additions, file.deletions)
                        Tick(done, say(R.string.review_read_file, file.path)) { files.tick(file.path, it) }
                    }
                }
            }
            if (files.more || files.error != null) item(key = "more") {
                val label = when {
                    files.error != null -> R.string.review_more_files_again
                    files.loading -> R.string.review_loading
                    else -> R.string.review_more_files
                }
                QuietAction(say(label), enabled = model.online && !files.loading) { files.retry() }
            }
        }
    }
}

/** What the list leaves out. Only shown where there is something to leave out. */
@Composable
internal fun FileFilters(tests: Boolean, read: Boolean, hideTests: Boolean, hideRead: Boolean, onTests: (Boolean) -> Unit, onRead: (Boolean) -> Unit) {
    if (!tests && !read) return
    Rows(Modifier.layoutWider(20.dp).padding(bottom = 8.dp)) {
        if (tests) ToggleRow(say(R.string.review_hide_tests), hideTests, onChange = onTests)
        if (read) ToggleRow(say(R.string.review_hide_read), hideRead, onChange = onRead)
    }
}
