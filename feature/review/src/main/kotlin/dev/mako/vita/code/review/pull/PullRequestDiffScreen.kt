package dev.mako.vita.code.review.pull

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.text
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.review.LinesBar
import dev.mako.vita.code.review.Links
import dev.mako.vita.code.review.QuietAction
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.Trouble
import dev.mako.vita.code.review.code.CodeActions
import dev.mako.vita.code.review.code.CodeNote
import dev.mako.vita.code.review.code.CodePage
import dev.mako.vita.code.review.code.CodeState
import dev.mako.vita.code.review.code.CodeSurface
import dev.mako.vita.code.review.code.FileHead
import dev.mako.vita.code.review.code.FindInCode
import dev.mako.vita.code.review.code.NoteCard
import dev.mako.vita.code.review.code.NoteEditor
import dev.mako.vita.code.review.code.PageFind
import dev.mako.vita.code.review.code.Picked
import dev.mako.vita.code.review.code.WrapButton
import dev.mako.vita.code.review.code.leftOut
import dev.mako.vita.code.review.code.rememberCodeInk
import dev.mako.vita.code.review.code.Written
import dev.mako.vita.code.review.code.lineDraft
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.headline
import dev.mako.vita.code.review.of
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.rememberFromBar
import dev.mako.vita.code.review.review
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayCount
import dev.mako.vita.code.review.sayNamed
import dev.mako.vita.code.review.toggle
import dev.mako.vita.code.review.work.linesLabel
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.dock.dockPadding
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.line
import dev.mako.vita.protocol.pull
import dev.mako.vita.protocol.review.DiffFile
import dev.mako.vita.protocol.review.Discussion
import dev.mako.vita.protocol.review.LineDraft
import dev.mako.vita.protocol.review.LinePosition
import dev.mako.vita.protocol.review.ReviewDraft
import dev.mako.vita.protocol.review.excerpt
import dev.mako.vita.protocol.review.findExcerpt
import dev.mako.vita.protocol.review.verdicts
import dev.mako.vita.protocol.take
import java.util.UUID
import kotlinx.coroutines.launch
import kotlinx.serialization.json.add

/** The field under a line of [file]: a new comment, or the draft [id] that is changed or moved. */
private data class Editing(val file: DiffFile, val line: Int, val id: String?) {
    val path get() = file.path
}

/** Picked lines of [file], for the bar. While [open] the next line that is touched is the last of them. */
private data class Held(val file: DiffFile, val lines: Picked, val open: Boolean) {
    fun until(line: Int) = lines.until(line).let { Held(file, it, open = it == lines) }
}

/** All changes of a pull request in one run, with its discussions under their lines. */
@Composable
fun PullRequestDiffScreen(route: Route.PullRequestDiff) {
    val navigator = LocalNavigator.current
    val target = rememberPullTarget(route.environmentId, route.projectId, route.host, route.repository, route.number)
    val model = rememberPull(target)
    val files = rememberPullFiles(model, route.commit, follow = false)
    val store = review()
    val graph = LocalGraph.current
    val prefs = graph.prefs
    val scope = rememberCoroutineScope()
    val ink = rememberCodeInk()
    val state = remember(route) { CodeState() }
    val draft by remember(model.draftKey) { store.draft(model.draftKey) }.collectAsStateWithLifecycle(ReviewDraft())
    var folded by remember(route) { mutableStateOf(emptySet<String>()) }
    var editing by remember(route) { mutableStateOf<Editing?>(null) }

    /** The words about a new line, or those of the draft [id] while it is changed. */
    fun words(id: String?) = graph.drafts.open(lineDraft(route.environmentId, listOfNotNull(model.draftKey, id).joinToString(" ")))
    val written = remember(route, model.draftKey) { Written { words(editing?.id) } }
    var moving by remember(route) { mutableStateOf<LineDraft?>(null) }

    /** The lines that were picked. What can be done with them stands in the bar. */
    var held by remember(route) { mutableStateOf<Held?>(null) }
    val bar = rememberFromBar()
    val context = LocalContext.current

    // Comments name the version they were written for, so a newer one asks for a reload first.
    val head = model.pull?.headSha
    var read by remember(route, files) { mutableStateOf<String?>(null) }

    /** While everything is read again: the round of the answer that names its [head]. */
    var again by remember(route, model.detail) { mutableStateOf<Int?>(null) }
    val fresh = model.freshHead
    LaunchedEffect(files, files.live, files.head, files.loading, files.error, head, fresh, again, model.detail.over) {
        val round = again
        if (round == null) {
            // Saved lines, and those the computer had from before a push, are of a version nobody can name.
            if (read != null || fresh == null || !files.live) return@LaunchedEffect
            if (files.head == fresh) read = fresh else files.follow(fresh)
        } else if (!files.loading && model.detail.over >= round) {
            // Without an answer the lines are still the old ones.
            if (files.error == null) read = fresh
            again = null
        }
    }
    val moved = route.commit == null && again == null && read != null && head != null && read != head
    val mayComment = route.commit == null && model.commentsOnLines && !moved && head != null

    fun putDown() {
        // Words about a new line wait for the next one that is touched. A draft is still there as it was.
        if (editing?.id != null) written.clear()
        editing = null
    }
    fun reload() {
        putDown()
        model.refresh { if (files.reload()) again = model.detail.round }
    }

    // The saved changes give way to the newest ones while somebody writes, and then the field follows the line it is about.
    LaunchedEffect(files.all, editing) {
        val at = editing ?: return@LaunchedEffect
        val now = files.all.filter { it.path == at.path }
        if (at.file in now) return@LaunchedEffect
        val found = now.firstNotNullOfOrNull { file -> findExcerpt(file.lines, excerpt(listOf(at.file.lines[at.line])), at.line, 1)?.let { Editing(file, it.first, at.id) } }
        if (found == null) putDown() else editing = found
        state.picked = found?.let { Picked(it.path, it.line, it.line) }
    }

    // Goes to the file the reader came for, loading further pages until it turns up.
    var arrived by rememberSaveable(route) { mutableStateOf(route.path == null) }
    LaunchedEffect(files.all, files.loading) {
        val path = route.path ?: return@LaunchedEffect
        if (arrived) return@LaunchedEffect
        files.keep(path)
        val file = files.all.find { it.path == path || it.previousPath == path }
        if (file == null) {
            if (files.more && !files.loading) files.loadMore()
            return@LaunchedEffect
        }
        val line = route.line?.let { wanted -> file.lines.indexOfFirst { (if (route.oldSide) it.old else it.new) == wanted }.takeIf { it >= 0 } }
        if (line != null) state.marked = Picked(file.path, line, line)
        state.jump(file.path, line, ink)
        // Only now, since pages that load meanwhile end the way there and it has to start again.
        arrived = true
    }

    fun open(file: DiffFile, line: Int, id: String? = null, body: String = "") {
        val text = words(id).string.ifBlank { body }
        held = null
        editing = Editing(file, line, id)
        written.text = text
        state.picked = Picked(file.path, line, line)
    }
    fun close() {
        written.clear()
        editing = null
        held = null
        state.clear()
    }
    fun save(file: DiffFile, line: Int, id: String?) {
        // A newer version may be known by now, but the line was found in this one.
        val head = read
        // Until the version is known a draft can get other words where it is, and nothing can be put on a line.
        val old = draft.comments.find { it.id == id }?.takeIf { head == null && moving == null }
        if (head == null && old == null) return navigator.toast(say(if (model.online) R.string.review_loading else R.string.review_connection_lost))
        val at = file.lines[line]
        val position = LinePosition.of(at) ?: return
        val next = old?.copy(body = written.text) ?: LineDraft(id ?: UUID.randomUUID().toString(), head ?: return, file.path, file.previousPath, position, at.text, written.text)
        store.editDraft(model.draftKey) { it.copy(comments = it.comments.filter { old -> old.id != next.id } + next) }
        moving = null
        close()
    }

    fun leave() {
        val at = editing ?: return
        // A draft stays as it was before it was opened.
        if (at.id != null) return close()
        editing = null
        state.clear()
        written.drop(navigator) { editing = at; state.picked = Picked(at.path, at.line, at.line) }
    }

    val threads = if (route.commit == null) model.activity.value?.reviewThreads.orEmpty().filter { !it.isOutdated } else emptyList()
    val drafts = if (route.commit == null) draft.comments.filter { it.headSha == (read ?: head) } else emptyList()
    val stale = if (route.commit == null && read != null) draft.comments.filter { it.headSha != read } else emptyList()
    val shown = files.shown
    val notes = remember(shown, threads, drafts, editing) {
        val byPath = shown.associateBy { it.path }
        buildList {
            for (thread in threads) {
                val file = byPath[thread.path] ?: continue
                val line = thread.line?.let { number -> file.lines.indexOfFirst { (if (thread.side == "left") it.old else it.new) == number } } ?: -1
                if (thread.line != null && line < 0) continue
                add(CodeNote("thread:${thread.id}", file.path, line) { ThreadCard(thread) { navigator.discussion(model, thread.id, files) } })
            }
            for (comment in drafts) {
                if (editing?.id == comment.id) continue
                val file = byPath[comment.path] ?: continue
                val line = file.lines.indexOfFirst { (if (comment.position.old) it.old else it.new) == comment.position.line }
                if (line < 0) continue
                add(CodeNote("draft:${comment.id}", file.path, line) { DraftCard(comment) { open(file, line, comment.id, comment.body) } })
            }
            editing?.let { at ->
                val file = byPath[at.path] ?: return@let
                add(CodeNote("editor", at.path, at.line) {
                    NoteEditor(
                        written.text, { written.text = it }, say(R.string.review_comment_on_line, file.lines.getOrNull(at.line)?.number?.toString().orEmpty()), if (moving != null) say(R.string.review_move_here) else say(R.string.review_keep_for_review), { save(file, at.line, at.id) }, { leave() }, model.suggestions(),
                        other = if (at.id != null && moving == null) say(R.string.review_delete) else null,
                        onOther = {
                            val gone = draft.comments.find { it.id == at.id }
                            store.editDraft(model.draftKey) { it.copy(comments = it.comments.filter { old -> old.id != at.id }) }
                            close()
                            if (gone != null) navigator.toast(say(R.string.review_draft_deleted), say(R.string.review_undo)) { store.editDraft(model.draftKey) { it.copy(comments = it.comments + gone) } }
                        },
                    )
                })
            }
        }
    }
    val actions = remember(mayComment, moving, model.pull?.headSha) {
        CodeActions(
            onLine = line@{ file, line ->
                val waiting = moving
                val begun = held?.takeIf { it.open && it.file === file && waiting == null }
                if (begun != null) {
                    held = begun.until(line).also { state.picked = it.lines }
                    return@line
                }
                held = null
                // Another line takes over what is being written, and a draft that was changed is kept before.
                editing?.takeIf { it.id != null && waiting == null && written.text.isNotBlank() }?.let { at -> files.shown.find { it.path == at.path }?.let { save(it, at.line, at.id) } }
                when {
                    waiting != null && mayComment -> open(file, line, waiting.id, waiting.body)
                    mayComment -> open(file, line)
                    state.picked?.let { it.path == file.path && line in it } == true -> state.clear()
                    // Where nothing can be said about a line it can still be taken along.
                    else -> held = Held(file, Picked(file.path, line, line), open = true).also { state.picked = it.lines }
                }
            },
            onHold = { file, line ->
                putDown()
                held = Held(file, Picked(file.path, line, line), open = true).also { state.picked = it.lines }
            },
            onNotice = files::loadSingle,
        )
    }
    val hidden = files.hiddenTests + files.hiddenViewed
    // A commit is known by what it says. Its number is a fact about it.
    val commit = route.commit?.let { oid -> model.activity.value?.commits?.find { it.oid == oid } }?.messageHeadline?.ifBlank { null }
    val title = if (route.commit == null) say(R.string.review_changes) else commit ?: say(R.string.review_commit, route.commit!!.take(7))
    val count = if (files.all.isEmpty()) null else listOfNotNull(if (commit != null) route.commit!!.take(7) else null, headline(R.plurals.review_files, files.all.size, files.more), if (hidden > 0) sayCount(R.plurals.review_files_hidden, hidden) else null, if (!model.online) say(R.string.review_offline) else null).joinToString("  ·  ")
    fun showFiles() = bar.open { done -> FilesSheet(model, files, done) { path -> scope.launch { folded = folded - path; state.jump(path, null, ink) } } }
    val picked = held
    PageDock(
        when {
            editing != null -> DockForm.Hidden
            picked != null -> DockForm.Write {
                val (file, range) = picked
                val lines = file.lines.subList(range.from, range.to + 1)
                LinesBar(
                    linesLabel(lines), if (picked.open) say(R.string.review_touch_last) else file.path.substringAfterLast('/'),
                    // A comment stands under one line, which its field names.
                    DockAct(say(R.string.review_comment_action), mayComment) { open(file, range.to) },
                    onCopy = { Links.copyLines(context, navigator, lines); held = null; state.clear() },
                ) { held = null; state.clear() }
            }
            route.commit != null -> DockForm.Hidden
            else -> changesForm(model, { state.current()?.path }, { showFiles() }, bar)
        },
    )
    BackHandler(picked != null || editing != null) { if (editing != null) leave() else { held = null; state.clear() } }
    val look = dockPadding(32.dp)
    val find = remember(route) { PageFind() }
    val wraps by prefs.state(AppearancePrefs.codeWordBreak)
    FindInCode(find, shown, state, ink) { folded = folded - it.path }
    CodePage(
        title, count, navigator::back,
        onTitle = { showFiles() },
        actions = {
            if (shown.isNotEmpty()) {
                IconButton(Icons.Search, say(R.string.review_find_in_changes)) { find.start() }
                WrapButton(wraps) { prefs[AppearancePrefs.codeWordBreak] = it }
            }
        },
        menu = {
            Menu(MenuHead(title, count), groups = listOf(
                listOfNotNull(
                    if (shown.isNotEmpty()) Act(say(dev.mako.vita.code.core.R.string.core_menu_find), icon = Icons.Search) { find.start() } else null,
                    if (model.asksAgent && route.commit == null && model.pull != null) agentPage(model, state.current()?.path) else null,
                    if (model.verdicts.isNotEmpty() && route.commit == null) Act(say(R.string.review_write_review), icon = Icons.WriteReview) { bar.open { done -> ReviewSheet(model, done) } } else null,
                    if (model.comments) Act(say(R.string.review_add_comment), icon = Icons.Comment) { bar.open { done -> CommentSheet(model, done) } } else null,
                ),
                listOf(
                    toggle(say(R.string.review_hide_test_files), files.hideTests, Icons.EyeOff) { files.setHideTests(it) },
                    toggle(say(R.string.review_hide_read_files), files.hideViewed, Icons.Read) { files.setHideViewed(it) },
                ),
                listOf(Act(say(R.string.review_load_again), icon = Icons.Refresh) { reload() }),
            ))
        },
        find = if (shown.isEmpty()) null else find, findLabel = say(R.string.review_find_in_changes),
        findLeft = remember(shown, files.more, files.partial, hidden) { leftOut(shown, files.more || files.partial, hidden) },
    ) {
        // The visible range can be identical after a refresh, or after a page full of
        // duplicates. Observe it again as soon as the next cursor becomes usable.
        val next = if (model.online) files.readyCursor else null
        if (shown.isEmpty()) {
            if (next != null) LaunchedEffect(files, next) { files.loadMore() }
            return@CodePage DiffEmpty(model, files)
        }
        CodeSurface(
            shown, state, actions, folded = folded, notes = notes, padding = look, contents = files::contents,
            onVisible = if (next == null) null else { range ->
                if (range.last >= shown.size - 3 && files.readyCursor == next) files.loadMore()
            },
            topCount = 1,
            top = {
                item(key = "notices", contentType = "notices") {
                    Column {
                        if (moved) Trouble(say(R.string.review_branch_moved), action = say(R.string.review_load_again)) { reload() }
                        if (files.partial) Text(say(R.string.review_changes_partial, model.forge.label), Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Vita.colors.muted)
                        if (moving != null) Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
                            Text(say(R.string.review_touch_new_line, moving!!.body.take(120)), Vita.type.small)
                            QuietAction(say(R.string.review_leave_it), color = Vita.colors.muted) { moving = null }
                        } else stale.firstOrNull()?.let { lost ->
                            Trouble(sayCount(R.plurals.review_stale_drafts, stale.size), action = say(R.string.review_move)) { moving = lost }
                        }
                    }
                }
            },
            bottom = {
                if (files.error != null) item(key = "error") { Trouble(files.error!!) { files.retry() } }
                else if (files.more && model.online) item(key = "more") { PullSkeletons(2) }
            },
        ) { section ->
            val path = section.file.path
            FileHead(section, path in folded, files.viewed(path), { folded = if (path in folded) folded - path else folded + path }, onTick = { on ->
                if (files.tick(path, on)) folded = if (on) folded + path else folded - path
            })
        }
    }
}

@Composable
internal fun DiffEmpty(model: PullModel, files: PullFiles) = Column(Modifier.verticalScroll(rememberScrollState()).padding(dockPadding(32.dp)).padding(top = 24.dp)) {
    val filtered = files.all.isNotEmpty()
    val onlyTests = files.hiddenViewed == 0
    val error = files.error
    val inset = Modifier.padding(horizontal = 24.dp)
    when {
        error != null -> Trouble(error) { files.retry() }
        files.more && !model.online -> Text(say(R.string.review_connection_lost), Vita.type.body, inset, color = Vita.colors.muted)
        files.more -> PullSkeletons()
        files.partial -> Text(say(R.string.review_changes_partial, model.forge.label), Vita.type.body, inset, color = Vita.colors.muted)
        filtered -> Text(say(if (onlyTests) R.string.review_only_tests else R.string.review_all_read), Vita.type.body, inset)
        !model.online -> Text(sayNamed(R.string.review_changes_wait, R.string.review_changes_wait_unnamed, model.connection?.saved?.label), Vita.type.body, inset, color = Vita.colors.muted)
        !files.loaded -> PullSkeletons()
        else -> Text(say(R.string.review_nothing_changed), Vita.type.body, inset, color = Vita.colors.muted)
    }
    if (filtered) {
        QuietAction(say(if (onlyTests) R.string.review_show_test_files else R.string.review_show_again), Modifier.padding(start = 12.dp)) {
            files.setHideTests(false)
            if (!onlyTests) files.setHideViewed(false)
        }
    }
}

@Composable
private fun ThreadCard(thread: Discussion, onOpen: () -> Unit) = NoteCard(onOpen) {
    val first = thread.comments.firstOrNull()
    Row {
        Text(first?.author?.login ?: say(R.string.review_discussion), Vita.type.label, Modifier.weight(1f), maxLines = 1)
        Text(listOfNotNull(if (thread.isResolved) say(R.string.review_resolved) else null, if (thread.count > 1) sayCount(R.plurals.review_replies, thread.count - 1) else null).joinToString("  ·  "), Vita.type.small, color = Vita.colors.muted)
    }
    Text(first?.body.orEmpty().replace(Regex("<!--[\\s\\S]*?-->"), "").trim(), Vita.type.body, color = if (thread.isResolved) Vita.colors.muted else Vita.colors.ink, maxLines = if (thread.isResolved) 1 else 4)
}

@Composable
private fun DraftCard(draft: LineDraft, onOpen: () -> Unit) = NoteCard(onOpen) {
    Text(draft.body, Vita.type.body, maxLines = 6)
    Text(say(R.string.review_goes_with_review), Vita.type.small, color = Vita.colors.teal)
}
