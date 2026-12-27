package dev.mako.vita.code.composer

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.PendingMove
import dev.mako.vita.code.data.ThreadMove
import dev.mako.vita.code.data.openLink
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Dot
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.ListCards
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Page
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ThingRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.DockRoom
import dev.mako.vita.code.ui.dock.LocalDockHeight
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.cloneUrl
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.readRepository
import dev.mako.vita.protocol.repositoryName
import dev.mako.vita.protocol.repositoryPath
import dev.mako.vita.protocol.str
import java.io.IOException
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class Forge(val kind: String, val name: String, val ready: Boolean, val host: String?, val account: String?) {
    // Picking one account does not authorize publishing to a different account after reconnecting.
    val identity = listOf(kind, host.orEmpty(), account.orEmpty())
}

internal class Found(val kind: String?, val name: String, val repository: String?, val url: String) {
    val address: String get() = url.ifEmpty { repository.orEmpty() }
}

private const val GitHubAppInstall = "https://github.com/apps/t3-code-for-github/installations/new"

private const val SignInCheckMs = 15_000L

private enum class Step { Source, New, Folder, Address, Repository, Destination, Moving }

/** Option values arrive as the value itself, or wrapped with a tag. */
private fun JsonElement?.option(): String? = str() ?: obj()?.takeIf { it["_tag"].str() == "Some" }?.get("value").str()

private fun forges(answer: JsonObject?, offered: JsonObject?): List<Forge> = answer?.get("sourceControlProviders").arr().orEmpty().mapNotNull { it.obj() }
    .filter { offered?.get(it["kind"].str().orEmpty()).bool() != false }
    .map { row ->
        val auth = row["auth"].obj()
        val installed = row["status"].str() == "available"
        val signedIn = auth?.get("status").str() == "authenticated"
        Forge(
            row["kind"].str().orEmpty(), row["label"].str().orEmpty(), installed && signedIn,
            auth?.get("host").option(), auth?.get("account").option(),
        )
    }.sortedBy { !it.ready }

@Composable
fun AddProjectScreen(route: Route.AddProject) = AddProjectScreen(route, GitHubRepositories)

@Composable
internal fun AddProjectScreen(route: Route.AddProject, repositories: RepositorySource) {
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val connections by graph.environments.connections.collectAsStateWithLifecycle()
    val all = connections ?: return
    var chosen by rememberSaveable { mutableStateOf(route.environmentId) }
    // A repository from a link only fills in the form. Nothing is cloned before the user says so.
    val wanted = remember(route) { route.repository?.let(::readRepository) }
    val first = if (wanted != null) Step.Destination else if (route.repository != null) Step.Address else Step.Source
    val move = route.move
    val moves by graph.moves.all.collectAsStateWithLifecycle()
    // Someone who comes back while the project is still on its way picks up where they left.
    var step by rememberSaveable { mutableStateOf(if (move != null && moves.any { it.thread == move && it.targetId == route.environmentId }) Step.Moving else first) }
    // Only the screen on which the user agreed to the move carries it out by itself.
    var agreed by remember { mutableStateOf(false) }
    val linked = remember(wanted) { wanted?.let { Found(null, it.path.substringAfterLast('/'), it.path, "https://${it.host}/${it.path}") } }
    var found by remember { mutableStateOf(linked) }
    var forge by remember { mutableStateOf<Forge?>(null) }
    LaunchedEffect(all) {
        if (route.repository == null || chosen != null || all.isEmpty()) return@LaunchedEffect
        val ready = combine(all.map { it.link }) { links -> links.indexOfFirst { it == Link.Online } }.first { it >= 0 }
        if (chosen == null) chosen = all[ready].id
    }
    // Each computer keeps the path that was typed for it.
    val paths = remember { mutableStateMapOf<String, String>() }
    val connection = if (chosen == null) all.firstOrNull() else all.find { it.id == chosen }
    var repositoryNameInput by remember(connection, forge) { mutableStateOf("") }
    // Pasted addresses can contain credentials. Keep this field out of saved instance state.
    var address by remember(route) { mutableStateOf(route.repository.orEmpty()) }

    fun back() = if (step == first || step == Step.Moving) navigator.back() else when (step) {
        Step.Source -> navigator.back()
        Step.Destination -> step = if (forge != null) Step.Repository else Step.Address
        else -> step = Step.Source
    }
    BackHandler(enabled = step != first && step != Step.Moving) { back() }

    if (connection == null && all.isNotEmpty()) {
        // Never apply a path or a move meant for a computer that was removed to another one.
        Page(stringResource(R.string.composer_add_project), navigator::back) {
            item {
                Empty(stringResource(R.string.composer_not_connected), stringResource(R.string.composer_host_gone),
                    action = if (move == null) stringResource(R.string.composer_choose_computer) else null) {
                    chosen = null
                    forge = null
                    found = linked
                    step = first
                }
            }
        }
        return
    }
    if (connection == null) {
        Page(stringResource(R.string.composer_add_project), navigator::back) { item { Empty(stringResource(R.string.composer_no_computer_yet), stringResource(R.string.composer_projects_live_on_your_computers_pair_one), action = stringResource(R.string.composer_pair_a_computer)) { navigator.open(Route.Pair()) } } }
        return
    }
    // Each with the computer as its key, or they tell of the last one for a moment after a change.
    val link by key(connection) { connection.link.collectAsStateWithLifecycle() }
    val config by key(connection) { connection.config.collectAsStateWithLifecycle() }
    val scopes by key(connection) { connection.scopes.collectAsStateWithLifecycle() }
    val settings = config?.settings
    val base = settings?.get("addProjectBaseDirectory").str()?.ifBlank { null } ?: "~/"
    // It leads on to the new project, and nobody who left is taken there.
    val stepScope = key(connection, step) { rememberCoroutineScope() }
    val answering = remember(stepScope) { Answering(stepScope, connection.saved.label) }
    val mayAdd = scopes.allow(Scope.OrchestrationOperate)
    val mayClone = mayAdd && scopes.allow(Scope.SourceControlWrite)
    val blocked = when {
        link != Link.Online -> stringResource(R.string.composer_isnt_connected, connection.saved.label)
        !mayAdd -> stringResource(R.string.composer_this_phone_may_not_add_projects_on, connection.saved.label)
        else -> null
    }
    val cloneBlocked = blocked ?: if (mayClone) null else stringResource(R.string.composer_this_phone_may_not_clone_on, connection.saved.label)

    /** The project is there. Goes on to a new task, or to the thread that wants to move into it. */
    suspend fun arrive(projectId: String, title: String) {
        if (move == null) return openTask(graph, navigator, connection, projectId, route.prompt)
        graph.moves.expect(PendingMove(move, connection.id, projectId, title))
        agreed = true
        step = Step.Moving
    }

    when (step) {
        Step.Source -> {
            var refresh by remember { mutableIntStateOf(0) }
            val front = LocalOnTop.current
            val offered = settings?.get("offeredSourceControlProviders").obj()
            var discovered by remember(connection, link, offered, refresh) { mutableStateOf<List<Forge>?>(null) }
            var failed by remember(connection, link, offered, refresh) { mutableStateOf(false) }
            LaunchedEffect(connection, link, mayClone, offered, front, refresh) {
                if (link != Link.Online || !mayClone || !front) return@LaunchedEffect
                try {
                    val response = connection.call("server.discoverSourceControl").obj()
                    if (response?.get("sourceControlProviders").arr() == null) throw IOException()
                    discovered = forges(response, offered)
                    failed = false
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    failed = true
                }
            }
            fun begin(next: Step, provider: Forge? = null) {
                chosen = connection.id
                forge = provider
                step = next
            }
            Page(stringResource(R.string.composer_add_project), navigator::back) {
                if (all.size > 1 && move == null) {
                    item("hosts") {
                        Rows {
                            all.forEach { host ->
                                key(host.id) {
                                    val state by host.link.collectAsStateWithLifecycle()
                                    ThingRow(host.saved.label, if (state == Link.Online) null else stringResource(R.string.composer_not_connected), chosen = host.id == connection.id, lead = { Dot(if (state == Link.Online) Vita.colors.mint else Vita.colors.line) }) { chosen = host.id }
                                }
                            }
                        }
                    }
                    item("gap") { Text(stringResource(R.string.composer_add_from), Vita.type.label, Modifier.padding(start = 24.dp, top = 24.dp, bottom = 8.dp), color = Vita.colors.muted) }
                }
                if (link != Link.Online) {
                    item("offline") { Empty(stringResource(R.string.composer_is_away, connection.saved.label), stringResource(R.string.composer_projects_can_be_added_once_it_is), action = stringResource(R.string.composer_reconnect)) { connection.wake() } }
                    return@Page
                }
                if (!mayAdd) {
                    item("denied") { Empty(stringResource(R.string.composer_not_allowed), stringResource(R.string.composer_this_phone_may_not_add_projects_on, connection.saved.label)) }
                    return@Page
                }
                val ready = discovered.orEmpty().filter { it.ready }
                fun browses(one: Forge) = !graph.examples && githubLogin(one.kind, one.host, one.account) != null
                val lead = ready.firstOrNull { browses(it) } ?: ready.firstOrNull()
                item("sources") {
                    val machine = connection.saved.label
                    @Composable fun Account(one: Forge) = SourceRow(
                        if (browses(one)) stringResource(R.string.composer_browse_on, one.name) else one.name,
                        listOfNotNull(one.account, stringResource(R.string.composer_clones_to, machine)).joinToString(" · "), Icons.Branch,
                    ) { begin(Step.Repository, one) }
                    @Composable fun Setup() = SourceRow(stringResource(R.string.composer_setup_hosts), null, Icons.Key) { navigator.open(Route.Settings("code-hosts", connection.id)) }
                    Rows {
                        // An account is the shortest way for whoever knows no address. Its row is there from the start, so nothing below it moves once the computer has answered.
                        if (mayClone) when {
                            lead != null -> Account(lead)
                            discovered == null -> SourceRow(stringResource(R.string.composer_browse), if (failed) null else stringResource(R.string.composer_looking), Icons.Branch, enabled = false) { }
                            else -> Setup()
                        }
                        SourceRow(stringResource(R.string.composer_git_address), if (mayClone) stringResource(R.string.composer_clone_link_to, machine) else stringResource(R.string.composer_this_phone_may_not_clone_there), Icons.Link, mayClone) { begin(Step.Address) }
                        SourceRow(stringResource(R.string.composer_folder), stringResource(R.string.composer_already_on, machine), Icons.Folder) { begin(Step.Folder) }
                        if (config?.newProjectsRoot != null) SourceRow(stringResource(R.string.composer_new_project), stringResource(R.string.composer_an_empty_folder_with_git), Icons.Plus) { begin(Step.New) }
                        if (mayClone && lead != null) {
                            ready.filter { it !== lead }.forEach { one -> Account(one) }
                            if (discovered?.all { it.ready } == false) Setup()
                        }
                    }
                }
                if (mayClone && failed) item("unavailable") {
                    StatusLine(stringResource(R.string.composer_hosts_unavailable), action = stringResource(R.string.composer_try_again)) { refresh++ }
                }
            }
        }
        Step.New -> {
            var name by rememberSaveable { mutableStateOf("") }
            var publish by rememberSaveable(connection.id) { mutableStateOf<List<String>?>(null) }
            val offered = settings?.get("offeredSourceControlProviders").obj()
            var signedIn by remember(connection, link, mayClone, offered) { mutableStateOf(emptyList<Forge>()) }
            LaunchedEffect(connection, link, mayClone, offered) {
                if (link != Link.Online || !mayClone) return@LaunchedEffect
                signedIn = try {
                    forges(connection.call("server.discoverSourceControl").obj(), offered).filter { it.ready }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
            }
            val target = signedIn.find { it.identity == publish }
            val currentTarget by rememberUpdatedState(target)
            val busy = answering.busy != null
            val stop = blocked ?: if (publish != null && target == null) stringResource(R.string.composer_publish_sign_in) else null
            val create = when {
                busy -> R.string.composer_creating
                move == null -> R.string.composer_create_project
                else -> R.string.composer_create_and_move
            }
            ProjectForm(stringResource(R.string.composer_new_project), { back() }, stop ?: answering.problem,
                stringResource(create), stop == null && name.isNotBlank() && !busy, {
                val title = name.trim()
                answering.run("create") {
                    val made = connection.call("projects.createNew", buildJsonObject { put("name", title) }).obj()
                    val id = made?.get("projectId").str() ?: throw IOException("no project")
                    made?.get("commitError").str()?.let { navigator.toast(Language.resources.getString(R.string.composer_the_project_is_ready_but_its_first, it)) }
                    if (target != null) {
                        val cwd = made?.get("workspaceRoot").str()
                        val published = !cwd.isNullOrBlank() && connection.link.value == Link.Online &&
                            connection.scopes.value.allow(Scope.SourceControlWrite) && currentTarget?.identity == target.identity &&
                            publishPrivate(connection, target, cwd, title)
                        // Creation already succeeded. Offering Create again can duplicate the local project.
                        if (!published) navigator.toast(Language.resources.getString(R.string.composer_publish_incomplete))
                    }
                    arrive(id, title)
                }
            }) {
                TextBox(name, { if (!busy) { name = it; answering.problem = null } }, stringResource(R.string.composer_name), Modifier.padding(horizontal = 12.dp))
                val root = config?.newProjectsRoot.orEmpty()
                Text(if (name.isBlank()) root else childFolder(root, name.trim()), Vita.type.code, Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = Vita.colors.muted, maxLines = 2)
                if (signedIn.isNotEmpty() || publish != null) {
                    Text(stringResource(R.string.composer_private_repository), Vita.type.label, Modifier.padding(start = 24.dp, top = 12.dp, bottom = 4.dp), color = Vita.colors.muted)
                    Rows {
                        ValueRow(stringResource(R.string.composer_no_repository), enabled = !busy, chosen = publish == null) { publish = null }
                        signedIn.forEach { one ->
                            val account = listOfNotNull(one.account, one.host).joinToString(" · ").ifEmpty { null }
                            ValueRow(stringResource(R.string.composer_on_service, one.name), account,
                                enabled = !busy, chosen = publish == one.identity) {
                                publish = one.identity
                            }
                        }
                    }
                }
            }
        }
        Step.Folder -> {
            val path = paths[connection.id] ?: childFolder(base)
            ProjectForm(stringResource(R.string.composer_folder), { back() }, blocked ?: answering.problem, if (answering.busy != null) stringResource(R.string.composer_adding) else if (move == null) stringResource(R.string.composer_add_this_folder) else stringResource(R.string.composer_add_and_move), blocked == null && path.isNotBlank() && answering.busy == null, { answering.run("add") { addFolder(navigator, connection, path, { projectId, title -> arrive(projectId, title) }) } }) {
                FolderBrowser(connection, path, { paths[connection.id] = it; answering.problem = null }, Modifier.fillParentMaxHeight(0.8f))
            }
        }
        Step.Address -> {
            val url = cloneUrl(address)
            val problem = if (containsSignIn(address)) stringResource(R.string.composer_remote_private) else null
            val good = problem == null && Regex("(https?://|ssh://|git://|file://)\\S+|[\\w.-]+@[\\w.-]+:\\S+").matches(url) && repositoryName(url).isNotBlank()
            ProjectForm(stringResource(R.string.composer_git_address), { back() }, problem, stringResource(R.string.composer_continue), good, { found = Found(null, repositoryName(url), null, url); paths.remove("clone:${connection.id}"); step = Step.Destination }) {
                TextBox(address, { address = it }, "https://github.com/owner/name", Modifier.padding(horizontal = 12.dp))
                if (good && url != address.trim()) Text(stringResource(R.string.composer_clones, url), Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = Vita.colors.muted)
            }
        }
        Step.Repository -> {
            val from = forge
            if (from == null) {
                LaunchedEffect(Unit) { step = first }
                return
            }
            key(connection, from) {
                RepositoryPicker(connection, from, repositories, cloneBlocked, repositoryNameInput, { repositoryNameInput = it }, { back() }) {
                    if (step == Step.Repository && chosen == connection.id && forge === from) {
                        found = it
                        paths.remove("clone:${connection.id}")
                        step = Step.Destination
                    }
                }
            }
        }
        Step.Destination -> {
            val what = found
            if (what == null) {
                // What was looked up does not survive a restart of the app.
                LaunchedEffect(Unit) { step = first }
                return
            }
            // Until this is known, a clone would go out without the account that can read a private repository.
            var checked by remember(connection.id, link) { mutableStateOf(wanted == null) }
            if (wanted != null) LaunchedEffect(connection.id, link) {
                if (link != Link.Online) return@LaunchedEffect
                // With a signed-in account there, private repositories clone too.
                val signedIn = try {
                    // A computer that never answers must not hold back a public repository.
                    withTimeoutOrNull(SignInCheckMs) { connection.call("server.discoverSourceControl").obj() }
                        ?.let { forges(it, settings?.get("offeredSourceControlProviders").obj()) }?.find { it.ready && (it.host ?: "${it.kind}.com") == wanted.host }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
                forge = signedIn
                found = Found(signedIn?.kind, what.name, what.repository, what.url)
                checked = true
            }
            val key = "clone:${connection.id}"
            val relative = remember(what.url, settings) {
                if (settings?.get("ghqCloneLayout").bool() == true) repositoryPath(what.url) else null
            }
            val path = paths[key] ?: childFolder(base, relative ?: what.name)
            ProjectForm(stringResource(R.string.composer_clone, what.name), { back() }, cloneBlocked ?: answering.problem, if (answering.busy != null) stringResource(R.string.composer_starting) else if (cloneBlocked == null && !checked) stringResource(R.string.composer_looking) else if (move == null) stringResource(R.string.composer_clone_project) else stringResource(R.string.composer_clone_and_move), cloneBlocked == null && checked && path.isNotBlank() && answering.busy == null, {
                answering.run("clone") {
                    val id = UUID.randomUUID().toString()
                    val tracked = connection.descriptor.value?.has("projectCloneTracking") == true
                    val inside = move?.let { folderInRepository(graph, it) }.orEmpty()
                    // Written down first, so the thread can offer the move even if the app ends during the clone.
                    val pending = move?.let { graph.moves.expect(PendingMove(it, connection.id, id, what.name)) }
                    try {
                        if (tracked) connection.call("projectClone.start", buildJsonObject {
                            put("projectId", id)
                            put("title", what.name)
                            put("createdAt", Instant.now().toString())
                            if (what.kind != null) { put("provider", what.kind); put("repository", what.repository) } else put("remoteUrl", what.url)
                            put("destinationPath", path.trim())
                            if (inside.isNotEmpty()) put("subdirectory", inside)
                        }) else {
                            val done = connection.call("sourceControl.cloneRepository", buildJsonObject {
                                if (what.kind != null) { put("provider", what.kind); put("repository", what.repository) } else put("remoteUrl", what.url)
                                put("destinationPath", path.trim())
                            }).obj()
                            createProject(connection, id, what.name, listOf(done?.get("cwd").str() ?: path.trim(), inside).filter { it.isNotEmpty() }.joinToString("/"))
                        }
                    } catch (error: RpcException) {
                        pending?.let { graph.moves.drop(it.id) }
                        throw error
                    }
                    if (pending != null) {
                        agreed = true
                        step = Step.Moving
                    } else openTask(graph, navigator, connection, id, route.prompt)
                    graph.scope.launch { suggestApp(graph.context, navigator, connection, forge, what) }
                }
            }) {
                Text(stringResource(R.string.composer_from, what.address), Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 4.dp), color = Vita.colors.muted)
                if (route.repository != null) {
                    if (all.size > 1 && move == null) Rows { SourceRow(stringResource(R.string.composer_on_computer, connection.saved.label), stringResource(R.string.composer_tap_to_choose_another_computer), Icons.Machine, answering.busy == null) {
                        navigator.sheet { close ->
                            MachineSheet(all, connection.id, null) { machine ->
                                if (machine.id != connection.id) {
                                    forge = null
                                    if (linked != null) found = linked
                                }
                                // Also the one already shown, or whichever connects first would take its place.
                                chosen = machine.id
                                close()
                            }
                        }
                    } }
                    if (!route.prompt.isNullOrBlank()) Text(stringResource(R.string.composer_the_text_that_came_with_it_waits), Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Vita.colors.muted)
                }
                if (move != null) Text(stringResource(R.string.composer_moves_to_once_this_is_cloned_if, move.name(), connection.saved.label), Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Vita.colors.muted)
                FolderBrowser(connection, path, { chosen = connection.id; paths[key] = it; answering.problem = null }, Modifier.fillParentMaxHeight(0.8f), tail = what.name, label = stringResource(R.string.composer_where_to_put_it))
            }
        }
        Step.Moving -> {
            val pending = moves.find { it.thread == move && it.targetId == connection.id }
            val readiness = if (pending == null) null else rememberReadiness(connection, pending.projectId)
            val onTop = LocalOnTop.current
            fun go() {
                val id = pending?.id ?: return
                answering.run("move") {
                    try {
                        if (graph.moves.start(id)) navigator.toast(Language.resources.getString(R.string.composer_is_moving_to, checkNotNull(move).name(), connection.saved.label))
                    } catch (_: IOException) {
                        navigator.toast(Language.resources.getString(R.string.composer_the_connection_was_lost_the_thread_shows))
                    }
                    navigator.back()
                }
            }
            LaunchedEffect(readiness, agreed, onTop) {
                if (readiness != Readiness.Ready || !agreed || !onTop) return@LaunchedEffect
                agreed = false
                go()
            }
            // Started or dropped meanwhile, for example from the thread itself.
            LaunchedEffect(pending == null) { if (pending == null && answering.busy == null) navigator.back() }
            val busy = answering.busy != null || pending == null
            ProjectForm(stringResource(R.string.composer_move_to, connection.saved.label), { back() }, answering.problem, if (busy) stringResource(R.string.composer_moving) else stringResource(R.string.composer_move), !busy && readiness == Readiness.Ready, { go() }) {
                Text(
                    when (readiness) {
                        null -> stringResource(R.string.composer_looking_at, connection.saved.label)
                        Readiness.Ready -> if (busy) stringResource(R.string.composer_the_thread_moves_with_its_conversation_and) else stringResource(R.string.composer_is_ready_for, pending?.projectTitle.orEmpty(), move?.name().orEmpty())
                        is Readiness.Cloning -> readiness.words
                        is Readiness.Failed -> readiness.reason
                    },
                    Vita.type.body, Modifier.padding(horizontal = 24.dp, vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.muted,
                )
                if (!busy) {
                    Rows {
                        if (readiness is Readiness.Failed && readiness.again) SourceRow(stringResource(R.string.composer_try_cloning_again), null, Icons.Refresh) {
                            answering.run("retry") { connection.call("projectClone.retry", buildJsonObject { put("projectId", pending?.projectId) }); agreed = true }
                        }
                        SourceRow(stringResource(R.string.composer_dont_move), stringResource(R.string.composer_the_thread_stays_where_it_is_the), Icons.Close) {
                            answering.run("drop") { pending?.let { graph.moves.drop(it.id) }; navigator.back() }
                        }
                    }
                }
            }
        }
    }
}

/** One way to go on from here, known by its sign. */
@Composable
private fun SourceRow(name: String, detail: String?, icon: String, enabled: Boolean = true, onClick: () -> Unit) = ThingRow(name, detail, enabled = enabled, lead = { Icon(icon, size = 19.dp, color = Vita.colors.muted) }, onClick = onClick)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ProjectForm(
    title: String, onBack: () -> Unit, problem: String?, action: String?, enabled: Boolean, onAction: () -> Unit,
    cards: ListCards? = null, after: LazyListScope.() -> Unit = {}, content: @Composable LazyItemScope.() -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Count the target inset once. DockRoom includes both the keyboard and any waiting chat.
        val keyboard = WindowInsets.imeAnimationTarget
        val system = WindowInsets.navigationBars
        val dock = LocalDockHeight.current
        val reserved = with(LocalDensity.current) {
            (maxOf(keyboard.getBottom(this), system.getBottom(this)) + dock.returnHeight).toDp()
        }
        val inline = maxHeight - reserved < 244.dp
        val controls: @Composable () -> Unit = {
            Column {
                if (problem != null) {
                    val limit = if (inline) Modifier else Modifier.layout { measurable, constraints ->
                        val message = measurable.measure(constraints.copy(maxHeight = constraints.maxHeight / 3))
                        layout(message.width, message.height) { message.place(0, 0) }
                    }.verticalScroll(rememberScrollState())
                    Column(limit) {
                        StatusLine(problem, color = Vita.colors.rose, urgent = true, maxLines = Int.MAX_VALUE)
                    }
                }
                if (inline) {
                    if (action != null) Button(action, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), enabled = enabled, onClick = onAction)
                } else {
                    if (action != null) {
                        val go by rememberUpdatedState(onAction)
                        PageDock(remember(action, enabled) { DockForm.Actions(null, null, DockAct(action, enabled) { go() }) })
                    }
                    DockRoom()
                }
            }
        }
        val fixed = !inline && (problem != null || action != null)
        Page(title, onBack, modifier = if (fixed) Modifier else Modifier.imePadding(), footer = if (fixed) controls else null, cards = cards) {
            item("form", content = content)
            if (inline) item("action") { controls() }
            after()
        }
    }
}

private suspend fun publishPrivate(connection: EnvironmentConnection, target: Forge, cwd: String, title: String): Boolean {
    val slug = title.replace(Regex("[^A-Za-z0-9._-]+"), "-")
    return try {
        val result = connection.call("sourceControl.publishRepository", buildJsonObject {
            put("cwd", cwd)
            put("provider", target.kind)
            target.host?.takeIf { it.isNotBlank() }?.let { put("expectedHost", it) }
            put("repository", listOfNotNull(target.account, slug).joinToString("/"))
            put("visibility", "private")
        }).obj()
        result?.get("status").str() == "pushed"
    } catch (error: CancellationException) {
        throw error
    } catch (_: RpcException) {
        false
    } catch (_: IOException) {
        false
    }
}

private suspend fun createProject(connection: EnvironmentConnection, id: String, title: String, path: String) {
    connection.call("projects.mutate", buildJsonObject {
        put("type", "project.create")
        put("commandId", UUID.randomUUID().toString())
        put("projectId", id)
        put("title", title)
        put("workspaceRoot", path)
    })
}

/** A folder that already is a project is opened, and brought back when it was archived. */
private suspend fun addFolder(navigator: Navigator, connection: EnvironmentConnection, typed: String, arrive: suspend (projectId: String, title: String) -> Unit) {
    val path = projectFolder(typed)
    // The computer resolves links and "~". Older servers can still accept an exact path.
    val resolved = try {
        val answer = connection.call("filesystem.browse", buildJsonObject { put("partialPath", childFolder(path)) })
        answer.obj()?.get("parentPath").str()?.takeIf { it.isNotBlank() }?.let(::projectFolder)
    } catch (_: IOException) {
        null
    } catch (_: RpcException) {
        null
    } ?: path
    currentCoroutineContext().ensureActive()
    val known = connection.shell.value.projects.values.find { projectFolder(it.workspaceRoot) == resolved }
    if (known != null) {
        if (known.archivedAt != null) connection.call("projects.mutate", buildJsonObject {
            put("type", "project.update"); put("commandId", UUID.randomUUID().toString()); put("projectId", known.id); put("archived", false)
        })
        navigator.toast(Language.resources.getString(R.string.composer_is_already_a_project, known.title))
        arrive(known.id, known.title)
        return
    }
    val id = UUID.randomUUID().toString()
    val title = resolved.substringAfterLast('/').substringAfterLast('\\').ifEmpty { resolved }
    createProject(connection, id, title, resolved)
    arrive(id, title)
}

/** Goes on to a new task there. A [prompt] is only written into its draft, for the user to read and send. */
private suspend fun openTask(graph: Graph, navigator: Navigator, connection: EnvironmentConnection, projectId: String, prompt: String?) {
    val key = prompt?.ifBlank { null }?.let { text ->
        Drafts.task(UUID.randomUUID().toString()).also { key ->
            val draft = graph.drafts.open(key)
            draft.setText(text)
            draft.place = TaskPlace(connection.id, projectId)
        }
    }
    val arrived = withTimeoutOrNull(15_000) { connection.shell.first { projectId in it.projects } } != null
    if (!arrived) {
        navigator.toast(if (key != null) Language.resources.getString(R.string.composer_the_project_was_added_but_has_not, connection.saved.label) else Language.resources.getString(R.string.composer_the_project_was_added_but_has_not_2, connection.saved.label))
        navigator.back()
        return
    }
    navigator.back()
    navigator.open(Route.NewThread(connection.id, projectId, draftId = key))
}

private fun ThreadMove.name(): String = title.ifBlank { null }?.let { short(it, 40) } ?: Language.resources.getString(R.string.composer_untitled_thread)

/** Where below its repository the thread's project lies, so the clone opens at the same place. */
private fun folderInRepository(graph: Graph, move: ThreadMove): String {
    val shell = graph.environments.find(move.environmentId)?.shell?.value ?: return ""
    val project = shell.projects[shell.threads[move.threadId]?.projectId] ?: return ""
    return folderBelow(project.repositoryIdentity?.rootPath, project.workspaceRoot)
}

internal fun folderBelow(root: String?, folder: String): String {
    val base = root?.trimEnd('/', '\\')?.ifEmpty { null } ?: return ""
    if (!folder.startsWith(base) || folder.getOrNull(base.length) !in setOf('/', '\\')) return ""
    return folder.drop(base.length + 1).replace('\\', '/').trimEnd('/')
}

/** A machine that signs in through a GitHub app can only push where that app is installed. */
private suspend fun suggestApp(context: Context, navigator: Navigator, connection: EnvironmentConnection, forge: Forge?, what: Found) {
    if (forge == null || forge.kind != "github" || forge.host == null || what.repository == null) return
    val access = runCatching { connection.call("sourceControl.appAccess", buildJsonObject { put("provider", forge.kind); put("host", forge.host); put("repository", what.repository) }).obj()?.get("status").str() }.getOrNull()
    if (access != "not-covered") return
    val owner = what.repository.substringBefore('/')
    navigator.confirm(
        Language.resources.getString(R.string.composer_give_the_github_app_access_to, owner),
        Language.resources.getString(R.string.composer_it_isnt_installed_there_so_requests_for, what.repository), Language.resources.getString(R.string.composer_install_the_app), danger = false,
    ) {
        runCatching { context.openLink(GitHubAppInstall) }
    }
}
