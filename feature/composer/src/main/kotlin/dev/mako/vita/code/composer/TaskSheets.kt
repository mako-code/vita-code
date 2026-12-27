package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Dot
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.IconTile
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.ProjectTile
import dev.mako.vita.code.ui.Skeleton
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.SearchField
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.ThingRow
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.GitRef
import dev.mako.vita.protocol.GitStatus
import dev.mako.vita.protocol.ProjectMember
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.homePath
import dev.mako.vita.protocol.projectGroups
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private val pinnedMachines = pref("composerPinnedMachines", emptySet<String>())

@Composable
private fun Heading(text: String, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Vita.type.title, Modifier.weight(1f))
        action?.invoke()
    }
}

/** One row of a sheet, whose words stand below its title. */
@Composable
internal fun PickRow(title: String, detail: String?, on: Boolean, enabled: Boolean = true, icon: String? = null, path: Boolean = false, lead: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) = ThingRow(
    title, detail?.let { if (path) homePath(it) else it }, Modifier.padding(horizontal = 4.dp), enabled, on, path, lead ?: icon?.let { { Icon(it, size = 19.dp, color = Vita.colors.muted) } }, trailing, onClick = onClick,
)

/** Every project on every computer. The same repository on two computers is one row. */
@Composable
internal fun ProjectSheet(all: List<EnvironmentConnection>, preferred: String, current: String?, onPick: (EnvironmentConnection, ProjectShell) -> Unit, onNone: (EnvironmentConnection) -> Unit, onAdd: () -> Unit) {
    val graph = LocalGraph.current
    val grouping by graph.prefs.state(DevicePrefs.projectGrouping)
    var query by rememberSaveable { mutableStateOf("") }
    val shells = all.map { it.shell.collectAsState().value }
    val links = all.map { it.link.collectAsState().value }
    val configs = all.map { it.config.collectAsState().value }
    val groups = remember(shells, grouping) {
        val mode = graph.groupMode()
        val scratch = configs.map { it?.scratchRoot }
        // Where work went on last comes first.
        val worked = HashMap<String, Long>()
        all.forEachIndexed { index, host -> shells[index].threads.values.forEach { worked.merge("${host.id}/${it.projectId}", it.latestUserMessageAt ?: it.createdAt, ::maxOf) } }
        projectGroups(all.flatMapIndexed { index, host -> shells[index].projects.values.filter { it.workspaceRoot != scratch[index] }.map { ProjectMember(host.id, it) } }, mode).filter { !it.archived }
            .sortedWith(compareBy({ !it.pinned }, { group -> -group.members.maxOf { worked["${it.environmentId}/${it.project.id}"] ?: 0 } }, { group -> -group.members.maxOf { it.project.updatedAt } }))
    }
    val shown = groups.filter { group -> query.isBlank() || group.label.contains(query.trim(), true) || group.members.any { it.project.title.contains(query.trim(), true) || it.project.workspaceRoot.contains(query.trim(), true) } }
    val scratchHost = all.filterIndexed { index, _ -> links[index] == Link.Online && configs[index]?.scratchRoot != null }.let { ready -> ready.find { it.id == preferred } ?: ready.firstOrNull() }
    val none = stringResource(R.string.composer_no_project)
    val without = current != null && all.indexOfFirst { it.id == preferred }.let { at -> at >= 0 && shells[at].projects[current]?.isScratch == true }
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Heading(stringResource(R.string.composer_where_should_it_happen)) { IconButton(Icons.Plus, stringResource(R.string.composer_add_a_project), onClick = onAdd) }
        if (groups.size > 7 || query.isNotBlank()) SearchField(query, stringResource(R.string.composer_find_a_project), { query = it }, Modifier.padding(horizontal = 12.dp).padding(bottom = 4.dp))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
            // The quickest start there is, so it does not stand behind all the projects.
            if (scratchHost != null && (query.isBlank() || none.contains(query.trim(), true))) item("scratch") { PickRow(none, stringResource(R.string.composer_an_empty_folder_on_for_questions_and, scratchHost.saved.label), without, lead = { IconTile(Icons.Threads, 32.dp) }) { onNone(scratchHost) } }
            items(shown, key = { it.key }, contentType = { "project" }) { group ->
                val member = group.members.filter { it.project.archivedAt == null }.let { open ->
                    fun online(it: ProjectMember) = all.indexOfFirst { host -> host.id == it.environmentId }.let { at -> at >= 0 && links[at] == Link.Online }
                    open.find { it.environmentId == preferred && online(it) } ?: open.find { it === group.representative && online(it) } ?: open.find(::online) ?: open.firstOrNull() ?: group.representative
                }
                val host = all.find { it.id == member.environmentId } ?: return@items
                val where = if (group.members.size > 1) stringResource(R.string.composer_on_3, listed(group.members.mapNotNull { one -> all.find { it.id == one.environmentId }?.saved?.label }.distinct())) else if (all.size > 1) "${host.saved.label} · ${homePath(member.project.workspaceRoot)}" else member.project.workspaceRoot
                PickRow(group.label, where, group.members.any { it.project.id == current && it.environmentId == preferred }, path = group.members.size == 1, lead = { ProjectTile(host.id, member.project, 32.dp) }) { onPick(host, member.project) }
            }
            if (shown.isEmpty()) item("none") {
                Text(
                    if (query.isNotBlank()) stringResource(R.string.composer_no_project_matches, query.trim()) else if (links.none { it == Link.Online }) stringResource(R.string.composer_your_computers_arent_connected_yet) else stringResource(R.string.composer_no_projects_yet_add_a_folder_or),
                    Vita.type.body, Modifier.padding(horizontal = 24.dp, vertical = 20.dp), color = Vita.colors.muted,
                )
            }
        }
    }
}

/** Which computer runs the task. A computer that is away says why and when it tries again. */
/** With [able] a computer needs more than to have the project, or something else instead. */
@Composable
internal fun MachineSheet(all: List<EnvironmentConnection>, current: String, project: ProjectShell?, able: ((EnvironmentConnection) -> Boolean)? = null, onPick: (EnvironmentConnection) -> Unit) {
    val graph = LocalGraph.current
    val colors = Vita.colors
    val pinned by graph.prefs.state(pinnedMachines)
    var open by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Heading(stringResource(R.string.composer_which_computer))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
            items(all.sortedBy { it.id !in pinned }, key = { it.id }) { host ->
                val link by host.link.collectAsStateWithLifecycle()
                val has = able?.invoke(host) ?: (project == null || counterpart(project, host) != null)
                // Without the project it can still take the task, if it has a place for tasks without one.
                val here = has || able == null && host.config.value?.scratchRoot != null
                val words = when (val now = link) {
                    Link.Online -> if (has) null else if (able != null) stringResource(R.string.composer_no_scratch, host.saved.label) else stringResource(R.string.composer_doesnt_have, project?.title.orEmpty())
                    Link.Connecting -> stringResource(R.string.composer_connecting_2)
                    is Link.Retrying -> if (open == host.id) now.reason else stringResource(R.string.composer_not_connected_3)
                    is Link.Blocked -> now.reason
                    else -> stringResource(R.string.composer_not_connected_3)
                }
                Column {
                    PickRow(host.saved.label, words, host.id == current, enabled = here, lead = { Dot(if (link == Link.Online) colors.mint else if (link == Link.Connecting) colors.iris else colors.line) }, trailing = {
                        IconButton(Icons.Pin, if (host.id in pinned) stringResource(R.string.composer_unpin, host.saved.label) else stringResource(R.string.composer_pin, host.saved.label), tint = if (host.id in pinned) colors.ink else colors.line) {
                            graph.prefs[pinnedMachines] = if (host.id in pinned) pinned - host.id else pinned + host.id
                        }
                    }) { onPick(host) }
                    if (link != Link.Online && link != Link.Connecting) Row(Modifier.padding(start = 44.dp)) {
                        if (link is Link.Retrying) Text(if (open == host.id) stringResource(R.string.composer_less) else stringResource(R.string.composer_why), Vita.type.label, Modifier.touchRow(inset = 0.dp) { open = if (open == host.id) null else host.id }.padding(vertical = 14.dp), color = colors.muted)
                        Text(stringResource(R.string.composer_reconnect_now), Vita.type.label, Modifier.touchRow(inset = 0.dp) { host.wake() }.padding(horizontal = 16.dp, vertical = 14.dp))
                    }
                }
            }
        }
    }
}

/** Where in the repository the work happens: the checkout as it is, or a new worktree beside it. */
@Composable
internal fun WorkSheet(connection: EnvironmentConnection, project: ProjectShell, draft: Draft, isGit: Boolean, repositories: List<Repository>, status: GitStatus?, defaultBranch: String?, close: () -> Unit) {
    val colors = Vita.colors
    val navigator = LocalNavigator.current
    val scopes by connection.scopes.collectAsStateWithLifecycle()
    val place = draft.place ?: return
    var query by rememberSaveable { mutableStateOf("") }
    var refs by remember { mutableStateOf<List<GitRef>?>(null) }
    var next by remember { mutableStateOf<Long?>(null) }
    var atRoot by remember { mutableStateOf<Boolean?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var round by remember { mutableStateOf(0) }
    val folders by produceState(emptyList<Folder>(), connection, project.id) { value = projectFolders(connection, project.id).filter { it.path.trimEnd('/') != project.workspaceRoot.trimEnd('/') } }
    fun work(folder: String?) {
        draft.place = place.copy(newWorktree = false, worktreePath = folder, branch = null, switchTo = null, repositories = null, fromRemote = false, pullRequest = null, branchChosen = true)
        close()
    }
    LaunchedEffect(query, round) {
        if (!isGit) return@LaunchedEffect
        if (query.isNotBlank()) delay(150)
        try {
            val page = listRefs(connection, project.workspaceRoot, query, refresh = query.isBlank() && round == 0)
            refs = page.refs
            next = page.next
            atRoot = page.atRoot
            note = null
        } catch (error: CancellationException) {
            throw error
        } catch (_: IOException) {
            note = Language.resources.getString(R.string.composer_isnt_connected, connection.saved.label)
        } catch (error: RpcException) {
            note = error.message
        }
    }

    fun choose(ref: GitRef) {
        val now = draft.place ?: return
        if (now.newWorktree) {
            draft.place = now.copy(branch = ref.name, branchChosen = true, pullRequest = null)
            close()
            return
        }
        if (ref.worktree != null && ref.worktree != project.workspaceRoot) {
            // The branch is already checked out next door, so the task goes there.
            if (atRoot != true) return navigator.toast(Language.resources.getString(R.string.composer_is_checked_out_in_another_worktree_and, ref.name))
            draft.place = now.copy(branch = ref.name, worktreePath = ref.worktree, switchTo = null, branchChosen = true, pullRequest = null)
            close()
            return
        }
        if (ref.current) {
            draft.place = now.copy(branch = null, worktreePath = null, switchTo = null, branchChosen = true, pullRequest = null)
            close()
            return
        }
        if (!scopes.allow(Scope.SourceControlWrite)) return navigator.toast(Language.resources.getString(R.string.composer_this_phone_may_not_switch_branches_on, connection.saved.label))
        // The folder is somebody's own, so it stays as it is until the task really starts.
        draft.place = now.copy(branch = null, worktreePath = null, switchTo = ref.name, branchChosen = true, pullRequest = null)
        close()
    }

    Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp)) {
        Segments(listOf(if (place.worktreePath != null) stringResource(R.string.composer_current_worktree) else stringResource(R.string.composer_current_checkout), stringResource(R.string.composer_new_worktree)), if (place.newWorktree) 1 else 0, Modifier.padding(horizontal = 12.dp)) { index ->
            draft.place = if (index == 1) place.copy(newWorktree = true, worktreePath = null, switchTo = null, branch = place.branch?.takeIf { place.newWorktree }, branchChosen = true, pullRequest = null) else place.copy(newWorktree = false, branch = null, repositories = null, fromRemote = false, branchChosen = true, pullRequest = null, worktreePath = place.worktreePath.takeIf { place.branch != null })
        }
        Text(
            if (place.newWorktree) stringResource(R.string.composer_the_agent_gets_a_copy_of_its) else place.switchTo?.let { stringResource(R.string.composer_folder_switches, it) } ?: stringResource(R.string.composer_the_agent_works_on_the_files_you),
            Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = colors.muted,
        )
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = 440.dp)) {
            if (place.newWorktree && repositories.isNotEmpty()) {
                val chosen = place.repositories ?: if (repositories.size <= 8) repositories.filter { it.ready }.map { it.path } else emptyList()
                item("repositories") {
                    Heading(stringResource(R.string.composer_repositories)) {
                        val every = chosen.size == repositories.count { it.ready }
                        Text(if (every) stringResource(R.string.composer_select_none_2) else stringResource(R.string.composer_select_all_2), Vita.type.label, Modifier.touchRow(inset = 0.dp) { draft.place = place.copy(repositories = if (every) emptyList() else repositories.filter { it.ready }.map { it.path }, branchChosen = true) }.padding(12.dp), color = colors.muted)
                    }
                }
                items(repositories, key = { "repository:${it.path}" }) { one ->
                    ToggleRow(one.name, one.path in chosen, Modifier.padding(horizontal = 4.dp), one.ready, if (one.ready) null else stringResource(R.string.composer_has_no_commits_yet)) { draft.place = place.copy(repositories = if (one.path in chosen) chosen - one.path else chosen + one.path, branchChosen = true) }
                }
                if (!isGit) item("each") { Text(stringResource(R.string.composer_each_repository_starts_from_its_own_default), Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = colors.muted) }
            }
            val pull = place.pullRequest
            if (pull != null) item("pull") { PickRow(stringResource(R.string.composer_worktree_of_pull, pullLabel(pull)), stringResource(R.string.composer_its_own_copy), true, icon = Icons.PullRequest) { close() } }
            if (!place.newWorktree && query.isBlank()) {
                val elsewhere = place.worktreePath != null && place.branch == null
                if (elsewhere || folders.isNotEmpty() || !isGit) item("root") { PickRow(stringResource(R.string.composer_the_project_folder), project.workspaceRoot, place.worktreePath == null && pull == null, icon = Icons.Folder, path = true) { work(null) } }
                items(folders, key = { "folder:${it.path}" }) { folder -> PickRow(folder.name, folder.path, elsewhere && place.worktreePath == folder.path, icon = Icons.Folder, path = true) { work(folder.path) } }
                item("another") {
                    val own = place.worktreePath?.takeIf { path -> elsewhere && folders.none { it.path == path } }
                    PickRow(stringResource(R.string.composer_another_folder_on, connection.saved.label), own, own != null, icon = Icons.Plus, path = true) {
                        navigator.sheet { done -> FolderSheet(connection, own ?: (project.workspaceRoot.trimEnd('/').substringBeforeLast('/') + "/"), { done(); work(it) }) }
                    }
                }
            }
            if (isGit) {
                if (place.newWorktree) item("remote") {
                    ToggleRow(stringResource(R.string.composer_start_from_the_remote), place.fromRemote, Modifier.padding(horizontal = 4.dp), note = stringResource(R.string.composer_fetches_first_so_the_work_begins_with)) { draft.place = place.copy(fromRemote = it, branchChosen = true) }
                }
                item("search") { TextBox(query, { query = it }, if (place.newWorktree) stringResource(R.string.composer_start_from_branch) else stringResource(R.string.composer_switch_to_branch), Modifier.padding(horizontal = 12.dp, vertical = 6.dp), leading = Icons.Search) }
                note?.let { text -> item("note") { StatusLine(text, stringResource(R.string.composer_try_again_3), colors.rose) { round++ } } }
                val rows = refs
                if (rows == null && note == null) item("loading") {
                    val slow by produceState(false) { delay(150); value = true }
                    if (slow) Column(Modifier.padding(horizontal = 24.dp)) {
                        repeat(4) { index ->
                            Skeleton(Modifier.padding(vertical = 16.dp).fillMaxWidth(if (index % 2 == 0) 0.64f else 0.4f).height(16.dp))
                        }
                    }
                }
                items(rows.orEmpty(), key = { "${it.remote}:${it.name}" }, contentType = { "branch" }) { ref ->
                    val facts = listOfNotNull(
                        if (ref.current) stringResource(R.string.composer_checked_out) else null, if (ref.default) stringResource(R.string.composer_default_3) else null, if (ref.remote) stringResource(R.string.composer_remote) else null, if (ref.worktree != null && !ref.current) stringResource(R.string.composer_in_a_worktree) else null,
                    )
                    val on = if (place.newWorktree) ref.name == (place.branch ?: defaultBranch) && !ref.remote else if (place.worktreePath != null) ref.worktree == place.worktreePath else ref.name == (place.switchTo ?: status?.branch)
                    PickRow(ref.name, facts.joinToString(" · ").ifEmpty { null }, on) { choose(ref) }
                }
                if (rows != null && rows.isEmpty()) item("empty") { Text(if (query.isBlank()) stringResource(R.string.composer_this_repository_has_no_branches_yet) else stringResource(R.string.composer_no_branch_matches, query.trim()), Vita.type.body, Modifier.padding(24.dp), color = colors.muted) }
                val cursor = next
                if (cursor != null) item("more") {
                    LaunchedEffect(cursor) {
                        runCatching { listRefs(connection, project.workspaceRoot, query, cursor) }.getOrNull()?.let { page -> refs = (refs.orEmpty() + page.refs).distinctBy { "${it.remote}:${it.name}" }; next = page.next }
                    }
                }
            }
        }
        if (place.newWorktree && (!isGit || repositories.isNotEmpty())) Button(stringResource(R.string.composer_done_2), Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), Tone.Quiet, onClick = close)
    }
}
