package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ThingRow
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.ProjectTile
import dev.mako.vita.code.ui.sign.TileProject
import dev.mako.vita.code.ui.sign.editSign
import dev.mako.vita.code.ui.sign.kind
import dev.mako.vita.code.ui.sign.tile
import dev.mako.vita.code.ui.sign.title
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.kit.SearchField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ProjectGroup
import dev.mako.vita.protocol.ProjectMember
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.util.UUID
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val MostFolders = 128

private const val FirstSearched = 12

/** A computer going offline can shorten the list while a search is still filtering it. */
internal fun showProjectSearch(count: Int, query: String) = count >= FirstSearched || query.isNotBlank()

@Composable
fun ProjectsPage(onBack: (() -> Unit)?) {
    var query by rememberSaveable { mutableStateOf("") }
    EachComputerPage(stringResource(R.string.settings_page_projects), onBack) { state ->
        val all = state.offered
        if (all.isEmpty()) return@EachComputerPage item(key = "none") { Empty(stringResource(R.string.settings_projects_none), stringResource(R.string.settings_projects_none_detail)) }
        if (showProjectSearch(all.size, query)) item(key = "search", contentType = "search") {
            SearchField(query, stringResource(R.string.settings_find), { query = it }, Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp))
        }
        val shown = if (query.isBlank()) all else all.filter { matches(query, listOf(it.label)) }
        if (shown.isEmpty()) return@EachComputerPage item(key = "nothing") { Empty(stringResource(R.string.settings_no_results), stringResource(R.string.settings_no_results_for, query.trim())) }
        section("choose") {
            shown.forEach { one -> ProjectDestination(one, state) }
        }
    }
}

@Composable
internal fun ProjectDestination(group: ProjectGroup, state: ScopeState) {
    val open = openSettings()
    val where = if (group.archived) stringResource(R.string.settings_scope_archived)
    else listed(group.members.mapNotNull { member -> state.machines.find { it.id == member.environmentId }?.label }.distinct())
    ProjectRow(group, where) { open("${SettingsPages.Projects}/${Uri.encode(group.key)}", null, it) }
}

@Composable
fun ProjectPage(key: String, onBack: (() -> Unit)?) {
    val open = openSettings()
    val leave = onBack ?: { open(SettingsPages.Projects, null, null) }
    val name = Uri.decode(key)
    EachComputerPage(stringResource(R.string.settings_scope_project), onBack) { state ->
        val group = state.groups.find { it.key == name }
        val shown = group?.members.orEmpty().mapNotNull { member -> state.available.find { it.id == member.environmentId }?.let { it to member } }
        if (group == null || shown.isEmpty()) return@EachComputerPage item(key = "gone") {
            Empty(stringResource(R.string.settings_scope_no_checkout_title), stringResource(R.string.settings_scope_no_checkout), action = stringResource(R.string.settings_projects_all)) { open(SettingsPages.Projects, null, null) }
        }
        item(key = "name") {
            Row(Modifier.padding(horizontal = 24.dp).padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ProjectTile(group.representative.environmentId, group.representative.project, 44.dp)
                Column(Modifier.weight(1f)) {
                    Text(group.label, Vita.type.title)
                    Text(pluralStringResource(R.plurals.settings_checkouts, shown.size, shown.size), Vita.type.small, color = Vita.colors.muted)
                }
            }
        }
        item(key = "manage:${group.key}") { ManageProject(group, shown, state, leave) }
    }
}

/** All checkouts of a project, the one it is known by first. They have one sign. */
private fun ProjectGroup.tiles(): List<TileProject> = (listOf(representative) + (members - representative)).mapNotNull { it.project.tile(it.environmentId) }

/** A project to choose. Held, it offers what can be done without opening it. */
@Composable
private fun ProjectRow(group: ProjectGroup, where: String, onOpen: (Rect?) -> Unit) {
    val menus = LocalMenus.current
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val origin = rememberOrigin(16.dp, 0.dp)
    val lead = group.representative
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    ThingRow(
        group.label, where, Modifier.onPlaced { place[0] = it }.menuOrigin(origin).held {
            val sign = Act(resources.getString(dev.mako.vita.code.core.R.string.core_sign)) { navigator.editSign(group.tiles()) }
            menus.open(Menu(MenuHead(group.label, where, tile = { ProjectTile(lead.environmentId, lead.project, 36.dp) }), groups = listOf(listOf(sign))), origin)
        },
        lead = { ProjectTile(lead.environmentId, lead.project, 32.dp) }, onClick = { onOpen(place[0]?.takeIf { it.isAttached }?.boundsInRoot()) },
    )
}

/** What stands for the project on this phone. */
@Composable
private fun SignRow(group: ProjectGroup) {
    val navigator = LocalNavigator.current
    val all = remember(group) { group.tiles() }
    val first = all.firstOrNull() ?: return
    val tiles = LocalGraph.current.tiles
    ValueRow(stringResource(dev.mako.vita.code.core.R.string.core_sign), stringResource((tiles.look.choices[first.key]?.kind ?: tiles.face(first).kind()).title)) { navigator.editSign(all) }
}

/** Sends a change of one checkout. Its command id makes a repeated request harmless. */
private suspend fun Machine.changeProject(id: String, type: String = "project.update", build: JsonObjectBuilder.() -> Unit) = connection.call("projects.mutate", buildJsonObject {
    put("type", type)
    put("commandId", UUID.randomUUID().toString())
    put("projectId", id)
    build()
})

@Composable
private fun ManageProject(group: ProjectGroup, shown: List<Pair<Machine, ProjectMember>>, state: ScopeState, onGone: () -> Unit) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    // Pinning and archiving are about the project everywhere, also where the filter looks away.
    val everywhere = group.members.map { member -> state.available.find { it.id == member.environmentId } to member }
    val away = everywhere.any { it.first == null }
    val organizes = everywhere.all { (machine, _) -> machine == null || (machine.may(Scope.OrchestrationOperate) && machine.config.can("projectOrganization")) }
    val canChange = shown.all { it.first.may(Scope.OrchestrationOperate) }
    val partial = shown.size < group.members.size

    /** One computer after another, stopping at the first that refuses. */
    fun run(work: suspend () -> Unit) {
        if (busy) return
        busy = true
        problem = null
        graph.scope.launch {
            attempt(work).onFailure { problem = it.message ?: resources.getString(R.string.settings_tools_failed) }
            busy = false
        }
    }

    /** What removing [members] would take away, and the work itself. */
    class Removal(val question: String, val detail: String, val go: () -> Unit)

    fun removal(members: List<Pair<Machine, ProjectMember>>): Removal {
        val whole = !partial && members.size == shown.size
        val shells = members.associate { (machine, _) -> machine.id to machine.connection.shell.value }
        fun threads(machine: Machine, member: ProjectMember) = shells.getValue(machine.id).threads.values.filter { it.projectId == member.project.id }
        val count = members.sumOf { (machine, member) ->
            val cut = shells.getValue(machine.id).olderSettled
            // Old settled threads are only counted by the server. Those that are listed anyway count once.
            val listed = threads(machine, member).filter { it.lineage.listed }
            val old = cut?.counts?.get(member.project.id) ?: 0
            val both = if (cut == null) 0 else listed.count { it.settledOverride == "settled" && (it.settledAt ?: Long.MAX_VALUE) < cut.beforeMillis }
            listed.size + (old - both).coerceAtLeast(0)
        }
        val title = if (whole) resources.getString(R.string.settings_project_remove_title, group.label) else resources.getString(R.string.settings_checkout_remove_title, listed(members.map { it.first.label }))
        val lines = listOf(
            if (count > 0) resources.getQuantityString(R.plurals.settings_project_threads, count, count) else resources.getString(R.string.settings_project_no_threads),
            resources.getString(if (whole) R.string.settings_project_drafts_removed else R.string.settings_project_drafts_moved),
            resources.getString(R.string.settings_project_files), if (whole) null else resources.getString(R.string.settings_project_others),
        )
        return Removal(title, lines.filterNotNull().joinToString(" ")) {
            run {
                val removed = mutableListOf<ProjectMember>()
                try {
                    members.forEach { (machine, member) ->
                        val connection = machine.connection
                        val shell = shells.getValue(machine.id)
                        // A previous request may have been in flight while the next computer changed.
                        check(graph.environments.connections.value.orEmpty().any { it === connection } &&
                            connection.scopes.value?.contains(Scope.OrchestrationOperate.wire) == true &&
                            connection.shell.value.projects[member.project.id]?.workspaceRoot == member.project.workspaceRoot
                        ) { resources.getString(R.string.settings_cleanup_changed) }
                        machine.changeProject(member.project.id, "project.delete") {
                            put("force", true)
                            // A thread started since the question was asked is not covered by the answer.
                            if (shell.sequence >= 0) {
                                put("expectedThreadIds", JsonArray(threads(machine, member).map { JsonPrimitive(it.id) }))
                                put("snapshotSequence", shell.sequence)
                            }
                        }
                        threads(machine, member).forEach { graph.drafts.discard(dev.mako.vita.code.data.Drafts.thread(machine.id, it.id)) }
                        removed += member
                    }
                } finally {
                    graph.drafts.removeCheckouts(group.members, removed)
                }
                if (whole) withContext(Dispatchers.Main) { onGone() }
            }
        }
    }

    @Composable
    fun RemoveRow(name: String, members: List<Pair<Machine, ProjectMember>>, enabled: Boolean) {
        // The confirmation belongs to these checkouts, even when a different row takes its place.
        key(group.members, members.map { (machine, member) -> Triple(machine.connection, machine.label, member) }) {
            var asked by remember { mutableStateOf<Removal?>(null) }
            AskRow(
                name, asked?.question ?: name, stringResource(R.string.settings_machine_remove_action),
                detail = asked?.detail, enabled = enabled, onAsk = { asked = if (it) removal(members) else null },
            ) { asked?.go?.invoke() }
        }
    }

    Column {
        Rows(Modifier.padding(bottom = 12.dp)) { shown.forEach { (machine, member) -> key(machine.id, member.project.id) { Checkout(machine, member) } } }
        Rows {
            ValueRow(stringResource(R.string.settings_project_name), group.label, enabled = canChange && !busy) {
                navigator.sheet { close ->
                    RenameSheet(group.label) { name ->
                        close()
                        run { shown.forEach { (machine, member) -> machine.changeProject(member.project.id) { put("title", name) } } }
                    }
                }
            }
            SignRow(group)
            if (organizes) {
                val offline = stringResource(R.string.settings_project_connect_all).takeIf { away }
                ToggleRow(stringResource(R.string.settings_machine_pin), group.pinned, enabled = !busy && !away, note = offline ?: stringResource(R.string.settings_project_pin_detail)) { on ->
                    run { everywhere.forEach { (machine, member) -> machine?.changeProject(member.project.id) { put("pinned", on) } } }
                }
                ToggleRow(stringResource(R.string.settings_scope_archived), group.archived, enabled = !busy && !away, note = offline ?: stringResource(R.string.settings_project_archive_detail)) { on ->
                    run { everywhere.forEach { (machine, member) -> machine?.changeProject(member.project.id) { put("archived", on) } } }
                }
            }
        }
        Problem(problem, Modifier.padding(horizontal = 4.dp))
        shown.forEach { (machine, member) ->
            // Two folders of one computer need more than its name.
            val title = if (shown.count { it.first.id == machine.id } > 1) "${machine.label} · ${member.project.workspaceRoot}" else machine.label
            Folders(machine, member, title, if (shown.size < 2) null else ({ RemoveRow(stringResource(R.string.settings_checkout_remove), listOf(machine to member), !busy && machine.may(Scope.OrchestrationOperate)) }))
        }
        Rows(Modifier.padding(top = 12.dp)) {
            RemoveRow(stringResource(if (partial) R.string.settings_checkout_remove else if (shown.size > 1) R.string.settings_project_remove_all else R.string.settings_project_remove), shown, canChange && !busy)
        }
        Note(stringResource(if (partial) R.string.settings_project_remove_partial else R.string.settings_project_remove_detail))
    }
}

@Composable
internal fun RenameSheet(name: String, onSave: (String) -> Unit) = ScrollableSettingSheet(stringResource(R.string.settings_project_name)) {
    var text by remember { mutableStateOf(name) }
    TextBox(text, { text = it }, stringResource(R.string.settings_project_name), Modifier.padding(horizontal = 12.dp))
    Button(stringResource(R.string.settings_save), Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 14.dp), enabled = text.isNotBlank() && text.trim() != name) { onSave(text.trim()) }
}

/** Where a checkout is: its computer, the branch it stands on and its folder. */
@Composable
private fun Checkout(machine: Machine, member: ProjectMember) {
    val root = member.project.workspaceRoot
    var branch by remember(machine.id, root) { mutableStateOf<Result<String?>?>(null) }
    LaunchedEffect(machine.id, root, machine.ready) {
        if (!machine.ready) return@LaunchedEffect
        val read = attempt { currentBranch(machine.connection.call("vcs.listRefs", buildJsonObject { put("cwd", root); put("refKind", "local"); put("limit", 20) }).obj()) }
        // What was known stays when the connection goes in the middle of asking again.
        if (read.isSuccess || branch == null) branch = read
    }
    val now = branch
    val says = when {
        now == null -> stringResource(R.string.settings_checking)
        now.isFailure -> stringResource(R.string.audit_branch_failed)
        else -> now.getOrNull() ?: stringResource(R.string.audit_branch_none)
    }
    ValueRow(machine.label, says, note = root)
}

/** The branch that is checked out, which the server lists first. None without a repository, or on a bare commit. */
internal fun currentBranch(refs: JsonObject?): String? =
    refs?.get("refs").arr().orEmpty().mapNotNull { it.obj() }.find { it["current"].bool() == true }?.get("name").str()

/** Repositories and folders that belong to a checkout, and those its workspace file suggests, with [remove] below them. There is no card without any of it. */
@Composable
private fun Folders(machine: Machine, member: ProjectMember, title: String, remove: (@Composable () -> Unit)?) {
    if (!machine.may(Scope.FilesystemRead)) {
        if (remove != null) Rows(Modifier.padding(top = 12.dp), title) { remove() }
        return
    }
    val graph = LocalGraph.current
    val resources = LocalResources.current
    var reads by remember { mutableIntStateOf(0) }
    var folders by remember { mutableStateOf<List<JsonObject>?>(null) }
    var suggested by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(machine.id, member.project.id, reads) {
        attempt { machine.connection.call("workspace.listFolders", change("projectId", JsonPrimitive(member.project.id))).obj()?.get("folders").arr().orEmpty().mapNotNull { it.obj() } }.onSuccess { folders = it }
        busy = false
    }
    LaunchedEffect(machine.id, member.project.workspaceRoot) {
        attempt { machine.connection.call("workspace.scanFolders", change("workspaceRoot", JsonPrimitive(member.project.workspaceRoot))).obj()?.get("folders").arr().orEmpty().mapNotNull { it.obj() } }
            .onSuccess { found -> suggested = found.filter { it["source"].str() == "code-workspace" } }
    }
    val edits = machine.may(Scope.OrchestrationOperate) && !busy
    fun save(build: JsonObjectBuilder.() -> Unit) {
        busy = true
        problem = null
        graph.scope.launch { attempt { machine.changeProject(member.project.id) { build() } }.onSuccess { reads++ }.onFailure { problem = it.message; busy = false } }
    }
    val tracked = folders.orEmpty()
    val offered = if (folders == null) emptyList() else suggested.filter { one -> tracked.none { it["path"].str() == one["path"].str() } }.distinctBy { it["path"].str() }
    if (tracked.isEmpty() && offered.isEmpty() && problem == null && remove == null) return
    Rows(Modifier.padding(top = 12.dp), title) {
        tracked.forEach { folder ->
            val path = folder["path"].str().orEmpty()
            val name = folder["name"].str() ?: path
            val state = stringResource(when (folder["state"].str()) { "git" -> R.string.settings_folder_git; "missing" -> R.string.settings_folder_missing; else -> R.string.settings_folder_plain })
            val there = folder["state"].str() != "missing"
            // What lies inside the project folder belongs to it for as long as it is there.
            if (folder["discovered"].bool() == true) ValueRow(name, state, enabled = there)
            else MenuRow(name, state) {
                Menu(
                    MenuHead(name, path),
                    groups = listOf(listOf(Ask(resources.getString(R.string.settings_folder_remove_action), resources.getString(R.string.settings_machine_remove_title, name), resources.getString(R.string.settings_machine_remove_action), enabled = edits) {
                        save { put("untrackFolders", JsonArray(listOf(JsonPrimitive(path)))) }
                    })),
                )
            }
        }
        offered.forEach { folder ->
            val path = folder["path"].str().orEmpty()
            val name = folder["name"].str().orEmpty().take(128).trim().ifEmpty { path }
            LinkRow(stringResource(R.string.settings_folder_add, name), detail = stringResource(R.string.settings_folder_suggested, path), enabled = edits) {
                if (tracked.count { it["discovered"].bool() != true } >= MostFolders) problem = resources.getString(R.string.settings_folder_limit, MostFolders)
                else save { put("trackFolders", JsonArray(listOf(buildJsonObject { put("path", path); put("name", name) }))) }
            }
        }
        Problem(problem)
        remove?.invoke()
    }
}
