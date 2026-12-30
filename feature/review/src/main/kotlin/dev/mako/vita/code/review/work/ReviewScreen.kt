package dev.mako.vita.code.review.work

import android.Manifest
import android.content.ClipboardManager
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.text
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import coil3.compose.AsyncImage
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.review.Glyphs
import dev.mako.vita.code.review.LineCounts
import dev.mako.vita.code.review.LinesBar
import dev.mako.vita.code.review.Links
import dev.mako.vita.code.review.PathText
import dev.mako.vita.code.review.QuietAction
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.Refreshing
import dev.mako.vita.code.review.Tick
import dev.mako.vita.code.review.Trouble
import dev.mako.vita.code.review.choices
import dev.mako.vita.code.review.code.ChangedSince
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
import dev.mako.vita.code.review.code.Written
import dev.mako.vita.code.review.code.leftOut
import dev.mako.vita.code.review.code.rememberCodeInk
import dev.mako.vita.code.review.code.rememberWritten
import dev.mako.vita.code.review.grouped
import dev.mako.vita.code.review.markOpen
import dev.mako.vita.code.review.of
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.placeOf
import dev.mako.vita.code.review.pull.FileFilters
import dev.mako.vita.code.review.pull.HiddenFiles
import dev.mako.vita.code.review.pull.PullSkeletons
import dev.mako.vita.code.review.rememberFromBar
import dev.mako.vita.code.review.review
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayCount
import dev.mako.vita.code.review.sayList
import dev.mako.vita.code.review.toggle
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.dock.dockPadding
import dev.mako.vita.code.ui.listCard
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.kind
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.line
import dev.mako.vita.protocol.review.DiffFile
import dev.mako.vita.protocol.review.DiffLine
import dev.mako.vita.protocol.review.LineSelection
import dev.mako.vita.protocol.review.WorkSource
import dev.mako.vita.protocol.review.excerpt
import dev.mako.vita.protocol.review.findExcerpt
import dev.mako.vita.protocol.review.turns
import dev.mako.vita.protocol.take
import dev.mako.vita.protocol.threadId
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

/** What a thread changed. Comments on lines go to the agent with the next message. */
@Composable
fun ReviewScreen(route: Route.Review) {
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val prefs = graph.prefs
    val scope = rememberCoroutineScope()
    val model = rememberWork(route.environmentId, route.threadId, route.path, route.runId)
    val draft = remember(route) { graph.drafts.open(Drafts.thread(route.environmentId, route.threadId)) }
    val ink = rememberCodeInk()
    val source = model.selected
    // Each source keeps its place, its colors and what is folded, for going back and forth between them.
    val states = remember(route) { HashMap<String?, CodeState>() }
    val view = model.viewKey
    val state = states.getOrPut(view) { CodeState() }
    val folds = remember(route) { mutableStateMapOf<String?, Map<String, Boolean>>() }
    // A file that was read is folded, and open again once it changes. What somebody folds or opens by hand stays so.
    val folded by remember(route, model) { derivedStateOf { folds[model.viewKey].orEmpty().let { byHand -> model.files.mapNotNullTo(HashSet<String>()) { file -> file.path.takeIf { byHand[it] ?: model.viewed(it) } } } } }
    fun fold(path: String, on: Boolean) { folds[view] = folds[view].orEmpty().let { if (on == model.viewed(path)) it - path else it + (path to on) } }
    val held = model.diff
    val patch = held?.patch
    val files = model.files
    // A selection means lines of exactly this version. Anything else would quote the wrong code.
    var editing by remember(source) { mutableStateOf<Picked?>(null) }
    val written = rememberWritten(route.environmentId, route.threadId)
    // An agent goes on working while somebody writes, and then the field follows the lines it is about.
    val about = remember(source) { arrayOfNulls<String>(1) }
    LaunchedEffect(view, held?.version) {
        val at = editing
        state.clear()
        if (at == null) return@LaunchedEffect
        val file = model.files.find(at::matches) ?: model.files.find { it.path == at.path }
        val lines = file?.lines.orEmpty()
        val found = about[0]?.let { findExcerpt(lines, it, at.from, at.to - at.from + 1) }?.let { at.copy(from = it.first, to = it.last, change = file?.change) }
        editing = found ?: lines.lastIndex.takeIf { it >= 0 }?.let { last -> at.copy(from = minOf(at.to, last), to = minOf(at.to, last), change = file?.change) }
        state.picked = editing
    }
    LaunchedEffect(source, held?.version, files) { if (source != null && files.isNotEmpty()) draft.moveNotes(source, files) }
    var arrived by rememberSaveable(route) { mutableStateOf(false) }
    var pulled by remember { mutableStateOf(false) }
    var wide by remember { mutableStateOf(false) }
    var listed by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(model.wanted, files) {
        val path = model.wanted ?: return@LaunchedEffect
        if (arrived || files.none { it.path == path }) return@LaunchedEffect
        arrived = true
        fold(path, false)
        state.jump(path, null, ink)
    }
    val title = model.sources.find { it.first == source }?.second ?: say(R.string.review_changes)
    fun selection(picked: Picked): LineSelection? = files.find(picked::matches)?.takeIf { picked.to < it.lines.size }?.let { LineSelection(source!!, title, it.path, it.lines, picked.from, picked.to) }
    fun quote(picked: Picked, comment: String, added: List<DraftFile> = emptyList()) {
        val lines = selection(picked) ?: return
        if (!draft.addNote(lines, comment)) return navigator.toast(say(R.string.review_message_full))
        draft.attach(added)
        // A quote from the bar is not what is being written, and that waits for its line.
        if (editing != null) written.clear()
        editing = null
        state.clear()
        navigator.toast(if (comment.isBlank()) say(R.string.review_quoted) else say(R.string.review_added), say(R.string.review_write)) { navigator.open(Route.Thread(route.environmentId, route.threadId)) }
    }
    fun edit(picked: Picked) {
        model.stay()
        about[0] = selection(picked)?.let { excerpt(it.picked) }
        editing = picked
    }
    fun leave() {
        val at = editing ?: return
        editing = null
        state.clear()
        written.drop(navigator) { edit(at); state.picked = at }
    }
    val waiting by remember(draft, source) { derivedStateOf { if (source == null) emptyList() else draft.notes(source, model.files) } }
    // Only once everything has been read is a comment without its lines one that lost them.
    val lost by remember(draft, source, held) { derivedStateOf { if (source == null || held?.settled != true || held.loading) emptyList() else draft.lostNotes(source, held.patch?.files.orEmpty()) } }
    var opened by remember { mutableStateOf(emptySet<String>()) }
    val notes = remember(waiting, editing, opened, files) {
        waiting.map { note ->
            CodeNote("note:${note.id}", note.path, note.line, note.change) {
                NoteCard({ opened = if (note.id in opened) opened - note.id else opened + note.id }) {
                    Text(note.text, Vita.type.body, maxLines = if (note.id in opened) Int.MAX_VALUE else 2)
                    if (note.id in opened) QuietAction(say(R.string.review_take_out), color = Vita.colors.muted) { draft.removeNote(note.id) }
                    else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (note.outdated) Text(say(R.string.review_outdated), Vita.type.small, color = Vita.colors.amber)
                        Text(say(R.string.review_goes_with_message), Vita.type.small, color = Vita.colors.teal)
                    }
                }
            }
        } + listOfNotNull(editing?.let { at -> CodeNote("editor", at.path, at.to, at.change) { WorkEditor(written, { leave() }) { text, pictures -> quote(at, text, pictures) } } })
    }
    val actions = remember(source, files) {
        CodeActions(
            onLine = { file, line ->
                val anchor = state.anchor
                when {
                    anchor != null && anchor.matches(file) -> {
                        state.picked = anchor.until(line)
                        state.anchor = if (line == anchor.from) anchor else null
                    }
                    else -> {
                        state.anchor = null
                        state.picked = Picked(file.path, line, line, file.change)
                        edit(state.picked!!)
                    }
                }
            },
            onHold = { file, line ->
                editing = null
                state.anchor = Picked(file.path, line, line, file.change)
                state.picked = state.anchor
            },
            onNotice = { model.need(listOf(it.path), retry = true) },
        )
    }
    val repositories = model.turn?.repositories.orEmpty().filter { it.files.isNotEmpty() && !it.relativePath.isNullOrEmpty() }
    val detail = listOfNotNull(
        repositories.find { it.relativePath == model.repository }?.name,
        if (model.all.isNotEmpty()) sayCount(R.plurals.review_files, model.all.size) else null,
        (model.hiddenTests + model.hiddenRead).takeIf { it > 0 }?.let { sayCount(R.plurals.review_files_hidden, it) }, if (!model.online) say(R.string.review_offline) else null,
    ).joinToString("  ·  ").ifEmpty { null }
    val menus = LocalMenus.current
    val bar = rememberFromBar()
    fun goTo(path: String) { scope.launch { fold(path, false); state.jump(path, null, ink) } }
    // One after the other, and from the end back to the first.
    var visited by remember(source) { mutableStateOf<String?>(null) }
    fun goToOutdated(all: List<DraftNote>) {
        val next = all[(all.indexOfFirst { it.id == visited } + 1) % all.size]
        visited = next.id
        scope.launch { fold(next.path, false); state.jump(next.path, next.line, ink) }
    }
    fun showFiles() = bar.open { close -> WorkFiles(model, close) { goTo(it) } }
    fun write() = navigator.open(Route.Thread(route.environmentId, route.threadId))
    WorkDock(
        state, editing, { selection(it) }, LineTalk({ quote(it, "") }) { edit(it) }, onLeave = { leave() },
        rest = DockForm.Actions(
            DockAct(say(R.string.review_ask_agent)) { write() }, if (files.isEmpty()) null else DockAct(say(R.string.review_files_title)) { showFiles() },
            // What was said about the lines lies in the message, and goes out with it.
            if (waiting.isEmpty()) null else DockAct(say(R.string.review_finish)) { write() },
        ),
    )
    val room = dockPadding(32.dp)
    val undo = rememberFileUndo(model)
    val find = remember(route) { PageFind() }
    FindInCode(find, files, state, ink) { fold(it.path, false) }
    CodePage(
        title, detail, navigator::back,
        onTitle = if (model.sources.size > 1) ({ origin ->
            menus.open(
                Menu(MenuHead(say(R.string.review_show_changes)), groups = listOf(model.sources.map { (id, name) ->
                    Act(name, when (id) { Branch -> say(R.string.review_since_base); Uncommitted -> say(R.string.review_uncommitted_detail); else -> null }, chosen = id == model.selected) { model.select(id) }
                })),
                origin,
            )
        }) else null,
        actions = { if (patch != null) LineCounts(model.all.sumOf { it.additions }, model.all.sumOf { it.deletions }, Modifier.padding(end = 4.dp)) },
        menu = {
            val places = listOf<Pair<String?, String>>(null to say(R.string.review_all_repositories)) +
                (if (model.turn?.files?.isNotEmpty() == true) listOf("" to say(R.string.review_thread_folder)) else emptyList()) + repositories.map { it.relativePath to it.name }
            Menu(MenuHead(title, detail), groups = listOf(
                listOfNotNull(
                    if (files.isNotEmpty()) Act(say(dev.mako.vita.code.core.R.string.core_menu_find), icon = Icons.Search) { find.start() } else null,
                    if (files.isNotEmpty()) Act(say(R.string.review_go_to_file), grouped(files.size), Icons.Files) { showFiles() } else null,
                    if (repositories.isNotEmpty()) choices(say(R.string.review_repository), places, model.repository, Icons.Folder) { model.repository = it } else null,
                ),
                listOfNotNull(
                    if (wide) toggle(say(R.string.review_show_list), listed, Icons.List) { listed = it } else null,
                    toggle(say(R.string.review_wrap_lines), prefs[AppearancePrefs.codeWordBreak], Icons.Wrap) { prefs[AppearancePrefs.codeWordBreak] = it },
                    if (model.turn != null) toggle(say(R.string.review_ignore_whitespace), model.ignoreWhitespace, Icons.Changes) { model.ignoreWhitespace(it) } else null,
                    toggle(say(R.string.review_hide_test_files), model.hideTests, Icons.EyeOff) { model.hideTests(it) },
                    toggle(say(R.string.review_hide_read_files), model.hideRead, Icons.Read) { model.hideRead(it) },
                ),
                if (!model.online) emptyList() else listOf(Act(say(R.string.review_load_again), icon = Icons.Refresh) { source?.let { model.load(it, force = true) } }),
            ))
        },
        find = if (files.isEmpty()) null else find, findLabel = say(R.string.review_find_in_changes),
        findLeft = remember(files, patch, model.hiddenTests + model.hiddenRead) { leftOut(files, patch?.problem != null, model.hiddenTests + model.hiddenRead) },
        place = if (source == null) null else ({ PlaceLine(localPlace(source, held?.source, model.branch)) }),
    ) {
        when {
            source == null || patch == null || patch.empty -> WorkEmpty(model, held, source)
            patch.raw != null -> SelectionContainer { WorkMessage(Modifier.padding(horizontal = 24.dp)) { Text(patch.notice.orEmpty(), Vita.type.small, Modifier.padding(bottom = 12.dp), color = Vita.colors.muted); Text(patch.raw!!, Vita.type.code) } }
            files.isEmpty() && model.hiddenRead > 0 -> WorkMessage {
                Text(say(R.string.review_all_read), Vita.type.body, Modifier.padding(horizontal = 24.dp))
                QuietAction(say(R.string.review_show_again), Modifier.padding(start = 12.dp)) { model.hideTests(false); model.hideRead(false) }
            }
            files.isEmpty() -> WorkMessage {
                Text(say(R.string.review_only_tests), Vita.type.body, Modifier.padding(horizontal = 24.dp))
                QuietAction(say(R.string.review_show_test_files), Modifier.padding(start = 12.dp)) { model.hideTests(false) }
            }
            else -> Refreshing(held.loading && pulled, { pulled = true; model.load(source, force = true) }) {
                BoxWithConstraints {
                    wide = maxWidth >= 1100.dp
                    Row {
                        if (wide && listed) Box(Modifier.width(300.dp).fillMaxHeight()) { SidePane(model, state) { goTo(it) } }
                        CodeSurface(
                            files, state, actions, Modifier.weight(1f), folded, notes, padding = room,
                            onVisible = { range -> model.need(files.subList(range.first, minOf(files.size, range.last + 4)).map { it.path } + if (held.lazy) files.drop(range.last + 4).take(28).filter { it.additions + it.deletions < 200 }.map { it.path } else emptyList()) },
                            topCount = 1,
                            top = {
                                item(key = "notices") {
                                    Column {
                                        if (held.error != null) Trouble(held.error!!) { model.load(source, force = true) }
                                        val outdated = waiting.filter { it.outdated }
                                        if (outdated.isNotEmpty()) Trouble(sayCount(R.plurals.review_outdated_notes, outdated.size), action = say(R.string.review_to_file)) { goToOutdated(outdated) }
                                        for (note in lost) LostNote(note, onOpen = model.cwd?.let { folder -> { navigator.open(Route.File(route.environmentId, folder, note.path, route.threadId)) } }) { draft.removeNote(note.id) }
                                        patch.notice?.let { Text(it, Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Vita.colors.muted) }
                                        val unknown = model.turn?.repositories.orEmpty().filter { it.unknown }
                                        if (unknown.isNotEmpty()) Text(sayCount(R.plurals.review_unrecorded, unknown.size, sayList(unknown.map { it.name })), Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Vita.colors.muted)
                                        HiddenFiles(model.hiddenTests, model.hiddenRead, { model.hideTests(false) }) { model.hideRead(false) }
                                    }
                                }
                            },
                        ) { section ->
                            val path = section.file.path
                            FileHead(section, path in folded, model.viewed(path), { fold(path, path !in folded) }, changed = model.changedSince(path), undo = undo, onTick = { on ->
                                model.tick(path, on)
                                fold(path, on)
                            })
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(held?.loading) { if (held?.loading == false) pulled = false }
}

/** What these changes are compared with. They lie in a folder of the computer and not on a host, and a pull request looks just like them. */
internal fun localPlace(source: String, git: WorkSource?, branch: String?): String {
    val head = git?.headRef?.takeIf { it != "HEAD" } ?: branch
    val range = when {
        source != Branch -> head
        git == null -> null
        git.baseRef == null -> say(R.string.review_no_base)
        else -> listOfNotNull(git.baseRef, head).joinToString(" → ")
    }
    return listOfNotNull(say(R.string.review_local), range).joinToString("  ·  ")
}

@Composable
private fun PlaceLine(words: String) = Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 2.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Icon(Icons.Branch, size = 14.dp, color = Vita.colors.muted)
    PathText(words, Modifier.weight(1f))
}

/** A comment whose lines are gone from these changes. It still goes out, so it has to be seen. */
@Composable
private fun LostNote(note: DraftNote, onOpen: (() -> Unit)?, onRemove: () -> Unit) = NoteCard {
    PathText(note.path)
    Text(note.text, Vita.type.body, maxLines = 4)
    Text(say(R.string.review_outdated), Vita.type.small, color = Vita.colors.amber)
    FlowRow {
        if (onOpen != null) QuietAction(say(R.string.review_open_file), onClick = onOpen)
        QuietAction(say(R.string.review_take_out), color = Vita.colors.muted, onClick = onRemove)
    }
}

@Composable
internal fun WorkMessage(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(dockPadding(32.dp)).padding(top = 24.dp), content = content)
}

@Composable
private fun WorkEmpty(model: WorkModel, held: dev.mako.vita.code.review.work.WorkDiff?, source: String?) = WorkMessage {
    when {
        source == null && model.turns == null && model.online -> PullSkeletons()
        source == null && !model.mayRead -> Text(say(R.string.review_turns_only), Vita.type.body, Modifier.padding(horizontal = 24.dp), color = Vita.colors.muted)
        source == null -> Text(say(R.string.review_work_empty), Vita.type.body, Modifier.padding(horizontal = 24.dp), color = Vita.colors.muted)
        held?.error != null -> Trouble(held.error!!) { model.load(source, force = true) }
        held?.patch?.empty == true && held.source?.kind == "branch-range" && held.source?.baseRef == null -> Text(say(R.string.review_no_base_detail), Vita.type.body, Modifier.padding(horizontal = 24.dp), color = Vita.colors.muted)
        held?.patch?.empty == true && (held.settled || !model.online) -> Text(if (source == Uncommitted) say(R.string.review_all_committed) else say(R.string.review_nothing_changed), Vita.type.body, Modifier.padding(horizontal = 24.dp), color = Vita.colors.muted)
        !model.online -> Text(say(R.string.review_changes_wait_unnamed), Vita.type.body, Modifier.padding(horizontal = 24.dp), color = Vita.colors.muted)
        else -> PullSkeletons()
    }
}

internal fun linesLabel(lines: List<DiffLine>): String {
    val first = lines.first().number
    val last = lines.last().number
    return if (first == null || last == null || first > last) sayCount(R.plurals.review_lines, lines.size) else if (first == last) say(R.string.review_line_label, first.toString()) else say(R.string.review_lines_label, first.toString(), last.toString())
}

/** What can be said to the agent about picked lines. */
internal class LineTalk(val quote: (Picked) -> Unit, val comment: (Picked) -> Unit)

/**
 * The bar while code is read. Picked lines take it over, and [rest] is what it holds else. The first line waits here for the
 * last one. Without a thread to [talk] to they can only be copied.
 */
@Composable
internal fun WorkDock(state: CodeState, editing: Picked?, selection: (Picked) -> LineSelection?, talk: LineTalk?, onLeave: () -> Unit, rest: DockForm) {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    fun copy(picked: Picked) {
        Links.copyLines(context, navigator, selection(picked)?.picked ?: return)
        state.clear()
    }
    val picked = state.picked
    BackHandler(picked != null || editing != null) { if (editing != null) onLeave() else state.clear() }
    PageDock(
        when {
            editing != null -> DockForm.Hidden
            picked == null -> rest
            else -> DockForm.Write {
                LinesBar(
                    selection(picked)?.let { linesLabel(it.picked) }.orEmpty(), if (state.anchor != null) say(R.string.review_touch_last) else sayCount(R.plurals.review_lines, picked.to - picked.from + 1),
                    talk?.let { DockAct(say(R.string.review_comment_action)) { it.comment(picked) } } ?: DockAct(say(dev.mako.vita.code.core.R.string.core_menu_copy)) { copy(picked) },
                    if (talk == null) null else ({ copy(picked) }), talk?.let { { it.quote(picked) } },
                ) { state.clear() }
            }
        },
    )
}

/** The comment field under a line, with room for pictures. */
@Composable
internal fun WorkEditor(written: Written, onCancel: () -> Unit, onDone: (String, List<DraftFile>) -> Unit) {
    val context = LocalContext.current
    val files = LocalGraph.current.drafts.files
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val text = written.text
    val menus = LocalMenus.current
    val origin = rememberOrigin(24.dp, 12.dp)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris -> scope.launch { written.pictures += importPictures(context, files, uris) } }
    var shot by rememberSaveable { mutableStateOf<String?>(null) }
    val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val copy = shot?.let { files.of(DraftFile(name = "", mimeType = "", sizeBytes = 0, file = it)) }
        shot = null
        if (copy == null) return@rememberLauncherForActivityResult
        if (saved && copy.length() > 0) written.pictures += DraftFile(name = "photo.jpg", mimeType = "image/jpeg", sizeBytes = copy.length(), file = copy.name, image = true) else copy.delete()
    }
    fun shoot() {
        val copy = files.create("jpg").apply { createNewFile() }
        shot = copy.name
        if (runCatching { take.launch(FileProvider.getUriForFile(context, "${context.packageName}.composer.files", copy)) }.isFailure) navigator.toast(say(R.string.review_no_camera))
    }
    // The app has a camera of its own, and so Android asks for leave before any camera may be used.
    val allow = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) shoot() else navigator.toast(say(R.string.review_no_camera)) }
    fun addPicture() {
        val copied = context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.description.hasMimeType("image/*") }?.let { clip -> (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri } }.orEmpty()
        menus.open(Menu(MenuHead(say(R.string.review_add_picture)), listOfNotNull(
            Act(say(R.string.review_photos), icon = Icons.Photos) { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            Act(say(R.string.review_camera), icon = Glyphs.Camera) { if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) shoot() else allow.launch(Manifest.permission.CAMERA) },
            if (copied.isEmpty()) null else Act(say(R.string.review_paste_picture), icon = Icons.Paste) { scope.launch { written.pictures += importPictures(context, files, copied) } },
        )), origin)
    }
    Box(Modifier.menuOrigin(origin)) {
        NoteEditor(
            text, { written.text = it }, say(R.string.review_tell_agent), if (text.isBlank()) say(R.string.review_quote) else say(R.string.review_comment_action), { onDone(text, written.pictures) }, onCancel, maySave = true,
            other = say(R.string.review_add_picture), onOther = { addPicture() },
            above = if (written.pictures.isEmpty()) null else ({
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    written.pictures.forEach { picture -> AsyncImage(files.of(picture), say(R.string.review_remove_picture, picture.name), Modifier.size(56.dp).press { written.pictures -= picture }.clip(Shapes.tile), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
                }
            }),
        )
    }
}

@Composable
private fun WorkFileRow(model: WorkModel, file: DiffFile, modifier: Modifier, inset: androidx.compose.ui.unit.Dp, onPick: () -> Unit) {
    val done = model.viewed(file.path)
    Row(modifier.fillMaxWidth().touchRow(inset = 0.dp, onClick = onPick).padding(start = inset), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            PathText(file.path.substringAfterLast('/'), Modifier, Vita.type.label, if (done) Vita.colors.muted else Vita.colors.ink)
            if (model.changedSince(file.path)) ChangedSince()
        }
        LineCounts(file.additions, file.deletions)
        Tick(done, say(R.string.review_read_file, file.path)) { model.tick(file.path, it) }
    }
}

@Composable
private fun WorkFiles(model: WorkModel, close: () -> Unit, onPick: (String) -> Unit) = SheetBody(sayCount(R.plurals.review_changed_files, model.all.size)) {
    FileFilters(model.anyTests, model.hideRead || model.anyRead, model.hideTests, model.hideRead, { model.hideTests(it) }) { model.hideRead(it) }
    LazyColumn(Modifier.weight(1f, fill = false)) {
        model.files.groupBy { it.path.substringBeforeLast('/', "") }.forEach { (folder, inside) ->
            item(key = "folder:$folder") { PathText(folder.ifEmpty { say(R.string.review_top_folder) }, Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp)) }
            items(inside, key = { "${it.path}:${it.change}" }) { file -> WorkFileRow(model, file, Modifier, 4.dp) { close(); onPick(file.path) } }
        }
    }
}

/** On a wide window the files stay beside the code and follow it. */
@Composable
private fun SidePane(model: WorkModel, state: CodeState, onPick: (String) -> Unit) {
    val here by remember(state) { derivedStateOf { state.current()?.path } }
    val mark = Vita.colors.lifted
    LazyColumn(contentPadding = dockPadding()) {
        itemsIndexed(model.files, key = { _, file -> "${file.path}:${file.change}" }) { index, file -> WorkFileRow(model, file, Modifier.listCard(placeOf(index, model.files.size)).markOpen(mark) { file.path == here }.padding(end = 12.dp), 24.dp) { onPick(file.path) } }
    }
}
