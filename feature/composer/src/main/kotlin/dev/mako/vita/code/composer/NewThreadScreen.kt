package dev.mako.vita.code.composer

import dev.mako.vita.code.ui.dock.LocalLift
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.ScreenKey
import dev.mako.vita.code.ui.OnScreenKey
import dev.mako.vita.code.ui.LocalForgeParts
import dev.mako.vita.code.ui.ProjectTile
import dev.mako.vita.code.ui.StartKind
import dev.mako.vita.protocol.plainComposerText
import kotlinx.coroutines.delay
import androidx.compose.runtime.DisposableEffect
import dev.mako.vita.protocol.moveTriage
import dev.mako.vita.protocol.isTriage
import dev.mako.vita.protocol.isWorking
import dev.mako.vita.protocol.homePath
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import dev.mako.vita.code.data.Language
import androidx.compose.ui.res.stringResource
import dev.mako.vita.protocol.WireJson
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import dev.mako.vita.code.ui.PolishState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import dev.mako.vita.code.ui.softEnds
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import dev.mako.vita.code.ui.dock.PageDock
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.code.data.firstMessageId
import dev.mako.vita.code.data.forTriage
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.WhileSeen
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.current
import dev.mako.vita.protocol.threadGroupsEnabled
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.titleSeed
import dev.mako.vita.protocol.trimMessage
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Where a new thread begins: what should happen, and below it what it will use, set to what the user most
 * likely wants. Writing and sending is always enough.
 *
 * It is no page. It is the bar grown tall, over the page it was opened from, and folds back into it.
 */
@Composable
fun NewThreadScreen(route: Route.NewThread) {
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val connections by graph.environments.connections.collectAsStateWithLifecycle()
    val key = route.draftId?.let { if (':' in it) it else Drafts.task(it) } ?: rememberSaveable { if (route.prompt == null && route.projectId == null && route.branch == null && route.worktreePath == null) graph.drafts.nextTask() else Drafts.task(UUID.randomUUID().toString()) }
    PageDock {
        val all = connections
        when {
            all == null -> Unit
            all.isEmpty() -> DockCard {
                Empty(
                    stringResource(R.string.composer_no_computer_yet),
                    stringResource(R.string.composer_pair_instructions),
                    action = stringResource(R.string.composer_pair_a_computer),
                ) { navigator.open(Route.Pair()) }
            }
            else -> Task(route, key, graph, all)
        }
    }
}

/** The place the user most likely means: what was asked for, what the draft says, then where they last were. */
internal fun firstPlace(graph: Graph, route: Route.NewThread, draft: Draft, all: List<EnvironmentConnection>): TaskPlace? {
    val hosts = if (route.environmentId == null) all else all.filter { it.id == route.environmentId }
    fun valid(place: TaskPlace?): TaskPlace? {
        if (place == null || place.projectId.isEmpty()) return null
        val host = hosts.find { it.id == place.environmentId } ?: return null
        val project = host.shell.value.projects[place.projectId] ?: return null
        return place.takeIf { project.archivedAt == null }
    }

    val kept = valid(draft.place)
    if (draft.key.startsWith("task:idea-") && route.projectId == null) return kept
    val id = route.projectId
    if (id != null) {
        // A stale link must never silently select another project or computer.
        val host = hosts.singleOrNull { it.shell.value.projects[id]?.let { project -> project.archivedAt == null } == true } ?: return null
        if (kept?.projectId == id && route.branch == null && route.worktreePath == null && route.group == null) return kept
        return TaskPlace(host.id, id, branch = route.branch, worktreePath = route.worktreePath,
            branchChosen = route.branch != null || route.worktreePath != null, group = route.group)
    }
    if (kept != null) return kept
    if (!graph.prefs[DevicePrefs.useLastProject]) return null
    valid(graph.prefs[ComposerPrefs.lastPlace])?.let { return TaskPlace(it.environmentId, it.projectId) }
    val open = hosts.flatMap { host -> host.shell.value.projects.values.filter { it.archivedAt == null }.map { host.id to it.id } }
    return open.singleOrNull()?.let { (host, project) -> TaskPlace(host, project) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Task(route: Route.NewThread, key: String, graph: Graph, all: List<EnvironmentConnection>) {
    val navigator = LocalNavigator.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val draft = remember(key) { graph.drafts.open(key) }
    val focus = remember { FocusRequester() }
    var begun by rememberSaveable(key) { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf(false) }
    var lost by remember { mutableStateOf(false) }
    /** A place nobody chose a computer for. It may still turn out that no agent there can start. */
    var unsettled by remember { mutableStateOf<TaskPlace?>(null) }
    var folderBefore by rememberSaveable(key) { mutableStateOf<String?>(null) }
    val dock = remember { DockShape(NowState()) }
    val lift = LocalLift.current
    val say: (String) -> Unit = { navigator.toast(it) }
    val forge = LocalForgeParts.current

    LaunchedEffect(key) {
        graph.drafts.awaitLoaded()
        if (!begun) {
            begun = true
            if (route.prompt != null && draft.blank) draft.setText(route.prompt.orEmpty())
            val kept = draft.place
            draft.place = firstPlace(graph, route, draft, all)
            if (draft.place == null) asking = !key.startsWith("task:idea-") else if (draft.place != kept) unsettled = draft.place
        }
    }

    val place = draft.place
    val connection = remember(place?.environmentId, all) { all.find { it.id == place?.environmentId } ?: all.find { it.id == route.environmentId } ?: all.first() }
    // Each with the computer as its key. Without one they tell of the last computer for a moment after a change, and a project of the next is not found there.
    val shell by key(connection) { connection.shell.collectAsStateWithLifecycle() }
    val config by key(connection) { connection.config.collectAsStateWithLifecycle() }
    val link by key(connection) { connection.link.collectAsStateWithLifecycle() }
    val scopes by key(connection) { connection.scopes.collectAsStateWithLifecycle() }
    val online = link == Link.Online
    val project = place?.let { shell.projects[it.projectId] }

    /** The same at this moment, for a sheet that was opened before the project was there. */
    fun projectNow(): ProjectShell? = draft.place?.let { at -> all.find { it.id == at.environmentId }?.shell?.value?.projects?.get(at.projectId) }
    // A project that disappeared leaves the text and asks for another place.
    LaunchedEffect(place?.projectId, shell.live, project == null) { if (begun && place != null && shell.live && projectNow() == null) { draft.place = null; lost = true; asking = true } }

    val cwd = place?.worktreePath ?: project?.workspaceRoot
    val catalog by produceState(ModelCatalog.Empty, config, project?.id, cwd) { value = withContext(Dispatchers.Default) { ModelCatalog.of(config, project?.id, cwd) } }
    val file by produceState<JsonObject?>(null, connection.id, project?.workspaceRoot, online) { value = if (online && project != null) projectFile(connection, project.workspaceRoot) else null }
    val defaults = remember(config, project, file, shell.threads.size) { taskDefaults(config, project, file, shell.threads.values.any { it.projectId == project?.id }) }
    val status = rememberGitStatus(connection, cwd)
    val repositories by produceState<List<Repository>>(emptyList(), connection.id, project?.id, online) { value = if (online && project != null) trackedRepositories(connection, project.id) else emptyList() }
    val isGit = status?.isRepository == true || project?.repositoryIdentity != null
    val branches = isGit || repositories.isNotEmpty()
    val defaultBranch by produceState<String?>(null, connection.id, project?.workspaceRoot, isGit, online) {
        value = if (isGit && online && project != null) runCatching { listRefs(connection, project.workspaceRoot, limit = 100).refs.let { refs -> (refs.find { it.default && !it.remote } ?: refs.find { it.default } ?: refs.find { it.current })?.name } }.getOrNull() else null
    }
    // Until the user decides, a task follows the project's habits, which can arrive after the screen.
    LaunchedEffect(place, defaults, branches) {
        val now = draft.place ?: return@LaunchedEffect
        if (now.branchChosen || now.worktreePath != null || now.pullRequest != null) return@LaunchedEffect
        val next = now.copy(newWorktree = defaults.worktree && branches, fromRemote = defaults.fromRemote && defaults.worktree && branches)
        if (next != now) draft.place = next
    }

    val lasts by graph.prefs.state(ComposerPrefs.lastModel)
    val defaultModel = remember(config, project, catalog) { config?.defaultModel(project, catalog) }
    val selection = remember(catalog, draft.model, defaultModel, lasts, connection.id) {
        catalog.forNewTask(draft.model, defaultModel, lasts[connection.id], config?.fallbackModel, System.currentTimeMillis())
    }
    /** What the task would use without a choice in it. */
    val usual = remember(catalog, defaultModel, lasts, connection.id) { catalog.pick(null, defaultModel, lasts[connection.id]) }
    val mode = draft.runtimeMode ?: defaults.runtimeMode ?: "full-access"
    val clone = rememberClone(connection, place?.projectId)

    fun move(host: EnvironmentConnection, target: ProjectShell) {
        val now = draft.place
        val same = now?.environmentId == host.id && now.projectId == target.id
        if (!same) {
            // A new worktree goes along as it was chosen. What the user has not decided follows the habits of the new project.
            val chosen = now?.takeIf { it.newWorktree && it.branchChosen }
            val next = TaskPlace(host.id, target.id, newWorktree = chosen != null, branch = chosen?.branch, fromRemote = chosen?.fromRemote == true, branchChosen = chosen != null, group = now?.group)
            draft.place = next
            if (now?.environmentId != host.id) draft.model = null
            if (next.branch != null || next.fromRemote) scope.launch {
                val lacks = lacking(host, target, next)
                // Whatever the user chose meanwhile stands.
                if (lacks.isEmpty() || draft.place != next) return@launch
                draft.place = next.copy(branch = next.branch.takeIf { Lacks.Branch !in lacks }, fromRemote = next.fromRemote && Lacks.Remote !in lacks)
                val words = Language.resources
                say(lacks.joinToString(" ") { if (it == Lacks.Branch) words.getString(R.string.composer_no_such_branch_there, target.title, next.branch) else words.getString(R.string.composer_no_remote_there, target.title) })
            }
        }
        asking = false
        lost = false
    }

    LaunchedEffect(unsettled) {
        val from = unsettled ?: return@LaunchedEffect
        val host = all.find { it.id == from.environmentId }
        if (host == null || from.branchChosen) return@LaunchedEffect
        withTimeoutOrNull(6_000) { combine(host.link, host.config) { _, _ -> host.agentReady(from.projectId) }.first { it != null } }
        val now = draft.place
        val target = host.shell.value.projects[from.projectId]
        // Whatever the user chose meanwhile stands.
        if (unsettled == null || target == null || now == null || now.environmentId != from.environmentId || now.projectId != from.projectId || now.branchChosen) return@LaunchedEffect
        withAgent(graph, all, host, target).let { (better, there) -> if (better !== host) move(better, there) }
        unsettled = null
    }

    /** Picks a project, and with it the computer that can start on it. */
    fun pick(host: EnvironmentConnection, target: ProjectShell) {
        unsettled = null
        withAgent(graph, all, host, target).let { (better, there) -> move(better, there) }
    }

    /**
     * Takes a task without a project to another computer. One that looks into an issue has its
     * session prepared there first, because the playbook it links exists only where it was written.
     */
    suspend fun moveScratch(host: EnvironmentConnection) {
        val from = draft.place
        if (host.id == from?.environmentId || switching != null) return
        switching = host.id
        try {
            val prepared = if (isTriage(draft.string)) host.call("server.prepareTriage", graph.environments.client.forTriage()).obj()?.get("prompt").str().orEmpty() else null
            val id = host.call("projects.ensureScratch").obj()?.get("projectId").str()
            val scratch = withTimeoutOrNull(15_000) { host.shell.first { id in it.projects }.projects[id] } ?: return say(Language.resources.getString(R.string.composer_did_not_answer_in_time, host.saved.label))
            // A place chosen while this waited stands, and text typed meanwhile is kept.
            if (draft.place != from) return
            if (prepared != null) moveTriage(draft.string, prepared).let { if (it != draft.string) draft.setText(it) }
            move(host, scratch)
        } catch (_: IOException) {
            say(Language.resources.getString(R.string.composer_isnt_connected, host.saved.label))
        } catch (error: RpcException) {
            say(error.message ?: Language.resources.getString(R.string.composer_triage_failed, host.saved.label))
        } finally {
            switching = null
        }
    }

    /** Takes the project along where the computer has it too. Where it has not, or none is chosen yet, the task goes on there without one. */
    fun toMachine(host: EnvironmentConnection) {
        unsettled = null
        val there = projectNow()?.takeIf { !it.isScratch }?.let { counterpart(it, host) }
        if (there != null) move(host, there) else scope.launch { moveScratch(host) }
    }

    fun takesTask(host: EnvironmentConnection): Boolean {
        val now = projectNow() ?: return true
        if (!now.isScratch) return counterpart(now, host) != null
        return host.config.value?.scratchRoot != null && (!isTriage(draft.string) || host.descriptor.value?.has("triage") == true)
    }

    /** Ctrl+Shift+H moves the task to the next computer that can take it. */
    fun nextMachine() {
        if (project == null) return
        val able = all.filter { it.id == connection.id || takesTask(it) }
        val next = able[(able.indexOfFirst { it.id == connection.id } + 1) % able.size]
        if (next.id == connection.id) return
        toMachine(next)
        view.announceForAccessibility(next.saved.label)
    }

    val onTop = LocalOnTop.current
    OnScreenKey(ScreenKey.NextMachine, enabled = onTop && !starting) { nextMachine() }
    val canSpeak = rememberCanDictate()
    val dictation = remember(graph) { Dictation.of(graph) }
    val speak by rememberUpdatedState(rememberDictationStart())
    if (onTop && begun && canSpeak) LaunchedEffect(draft) { SpeakNow.follow { if (!dictation.busy) speak(draft, null) } }
    // Whatever another app shares joins the task that is being written.
    DisposableEffect(key, onTop) {
        if (onTop) graph.drafts.onScreen = key
        onDispose { if (graph.drafts.onScreen == key) graph.drafts.onScreen = null }
    }

    suspend fun withoutProject(host: EnvironmentConnection) {
        if (switching != null) return
        switching = host.id
        try {
            val id = host.call("projects.ensureScratch").obj()?.get("projectId").str()
            val scratch = withTimeoutOrNull(15_000) { host.shell.first { id in it.projects }.projects[id] }
            if (scratch != null) move(host, scratch) else say(Language.resources.getString(R.string.composer_did_not_answer_in_time, host.saved.label))
        } catch (_: IOException) {
            say(Language.resources.getString(R.string.composer_isnt_connected, host.saved.label))
        } catch (error: RpcException) {
            say(Language.resources.getString(R.string.composer_could_not_start_without_a_project, error.message.orEmpty()))
        } finally {
            switching = null
        }
    }

    fun chooseProject() = navigator.sheet { close ->
        ProjectSheet(
            all, connection.id, place?.projectId, { host, target -> pick(host, target); close() },
            onNone = { host -> scope.launch { withoutProject(host); close() } }, onAdd = { close(); navigator.open(Route.AddProject(connection.id)) },
        )
    }
    LaunchedEffect(asking) {
        if (!asking) return@LaunchedEffect
        withTimeoutOrNull(1_500) { connection.shell.first { it.live } }
        // A task whose project was removed must not slip into another one unasked.
        if (!lost && draft.place == null) firstPlace(graph, route, draft, all)?.let { draft.place = it; unsettled = it }
        asking = false
    }

    // A pull request brings its own worktree. Without its chip the task goes back to the folder it had.
    LaunchedEffect(draft) {
        snapshotFlow { draft.place?.pullRequest != null && draft.liveRecords().none { it["pullRequest"].obj() != null } }.collect { gone ->
            val now = draft.place
            if (!gone || now == null) return@collect
            val before = folderBefore?.let { runCatching { WireJson.decodeFromString(TaskPlace.serializer(), it) }.getOrNull() }
            val restore = before?.takeIf { it.environmentId == now.environmentId && it.projectId == now.projectId }
            draft.place = (restore ?: TaskPlace(now.environmentId, now.projectId)).copy(group = now.group)
        }
    }

    val must = place?.newWorktree == true && place.repositories == null && repositories.size > 8
    val block = when {
        place == null || project == null -> stringResource(R.string.composer_choose_a_project_first)
        clone != null && clone.phase != "done" -> if (clone.phase == "running") stringResource(R.string.composer_this_starts_once_the_project_is_cloned) else stringResource(R.string.composer_the_project_was_not_cloned)
        !scopes.allow(Scope.OrchestrationOperate) && online -> stringResource(R.string.composer_this_phone_may_not_start_tasks_on, connection.saved.label)
        must -> stringResource(R.string.composer_choose_which_repositories_the_worktree_takes)
        place.repositories?.isEmpty() == true && place.newWorktree && !isGit -> stringResource(R.string.composer_choose_at_least_one_repository)
        place.newWorktree && isGit && place.branch == null && defaultBranch == null && online -> stringResource(R.string.composer_choose_a_branch_to_start_from)
        online && config != null && selection == null -> draft.model?.let { catalog.problem(it) }
            ?: stringResource(R.string.composer_no_agent_is_ready_on, connection.saved.label)
        online && selection != null && catalog.providers.isNotEmpty() -> catalog.problem(selection)
        else -> null
    }

    // Read apart, so that a key pressed in the field does not draw the whole page again.
    val carries by remember(draft) { derivedStateOf { draft.liveFiles().isNotEmpty() || draft.liveRecords().isNotEmpty() } }
    val tuning by remember(draft, catalog, selection, LocalConfiguration.current.locales) {
        derivedStateOf { catalog.summary(selection) { draft.string } }
    }
    val laterProblem = when {
        // A plan names what the agent may do, which is the computer's to say first.
        !online || config == null -> stringResource(R.string.composer_later_needs, connection.saved.label)
        connection.descriptor.value?.has("oneTimeSchedules") != true -> stringResource(R.string.composer_later_needs_update, connection.saved.label)
        carries -> stringResource(R.string.composer_later_is_text_only)
        place?.repositories != null || place?.pullRequest != null -> stringResource(R.string.composer_later_is_simple)
        place?.switchTo != null -> stringResource(R.string.composer_later_cant_switch)
        else -> null
    }
    // A time that went by while the draft lay there means nothing any more.
    WhileSeen(draft.later) { draft.later?.let { at -> delay((at - System.currentTimeMillis()).coerceAtLeast(0)); draft.later = null } }

    fun keep(target: TaskPlace, model: ModelSelection?, text: String) {
        graph.prefs[ComposerPrefs.lastPlace] = TaskPlace(target.environmentId, target.projectId)
        // Only here a model becomes the usual one. Before, it was tried. One that was chosen counts also where the computer has not been heard yet.
        (model ?: draft.model)?.let { ComposerPrefs.remember(graph.prefs, target.environmentId, it) }
        ComposerPrefs.remember(graph.prefs, SentPrompt(plainComposerText(text, catalog.mentions), "${target.environmentId}/${target.projectId}"))
    }

    /** Hands the task to its computer, which starts it by itself, with this phone or without. */
    suspend fun schedule(target: TaskPlace, model: ModelSelection, at: Long) {
        laterProblem?.let { return say(it) }
        starting = true
        try {
            val text = trimMessage(draft.string)
            val has = connection.descriptor.value
            // The answer can be lost although the task is there. Under the same id another try changes that one.
            val id = draft.planId ?: UUID.randomUUID().toString().also { draft.planId = it }
            connection.call("scheduledTasks.upsert", laterTask(id, target, titleSeed(text, emptyList()), text, model, mode, draft.plan == true, at, defaultBranch, has?.has("scheduledTaskThreadModes") == true, has?.has("scheduledTaskGateScripts") == true))
            keep(target, model, draft.string)
            Haptics.commit(view)
            graph.drafts.discard(key)
            navigator.back()
            navigator.toast(Language.resources.getString(R.string.composer_starts_by_itself, connection.saved.label, moment(java.time.Instant.ofEpochMilli(at).toString()).orEmpty()), Language.resources.getString(R.string.composer_show_scheduled)) { navigator.open(Route.Settings("scheduled-tasks", target.environmentId)) }
        } catch (_: IOException) {
            say(Language.resources.getString(R.string.composer_isnt_connected, connection.saved.label))
            Haptics.reject(view)
        } catch (error: RpcException) {
            draft.notice = error.message
            Haptics.reject(view)
        } finally {
            starting = false
        }
    }

    /** With [asked] the user has said that the folder may be switched although others may work there. */
    suspend fun start(asked: Boolean = false) {
        // The button hears of it only with the next picture.
        if (starting) return
        // A chip that was deleted leaves its file behind, so the draft alone does not tell.
        if (trimMessage(draft.string).isEmpty() && draft.liveFiles().isEmpty()) return
        if (place == null || project == null) return chooseProject()
        val target = place
        val model = selection
        block?.let { return say(it) }
        val at = draft.later
        if (at != null && at <= System.currentTimeMillis()) {
            draft.later = null
            return say(Language.resources.getString(R.string.composer_later_passed))
        }
        if (at != null && model != null) return schedule(target, model, at)
        // Without its time it would start at once.
        if (at != null) return say(laterProblem ?: Language.resources.getString(R.string.composer_later_needs, connection.saved.label))
        val foreign = draft.liveRecords().find { it["kind"].str() == "thread" && it["environmentId"].str() != target.environmentId }
        if (foreign != null && connection.descriptor.value?.has("peerLinks") != true) return say(Language.resources.getString(R.string.composer_is_on_another_computer_so_cant_read, foreign["title"].str().orEmpty(), connection.saved.label))
        val switch = target.switchTo
        val busy = shell.threads.values.any { it.projectId == project.id && it.worktreePath == null && it.isWorking }
        if (switch != null && switch != status?.branch && !asked && (busy || !online)) {
            val words = Language.resources
            val about = words.getString(R.string.composer_switch_about, homePath(project.workspaceRoot), connection.saved.label, switch)
            val why = if (busy) words.getString(R.string.composer_switch_busy) else words.getString(R.string.composer_isnt_connected, connection.saved.label)
            return navigator.confirm(words.getString(R.string.composer_switch_ask, switch), "$about $why", words.getString(R.string.composer_switch_and_start), danger = false) { scope.launch { start(asked = true) } }
        }
        starting = true
        val files = draft.liveFiles()
        val threadId = UUID.randomUUID().toString()
        val message = OutgoingMessage(
            messageId = firstMessageId(threadId), text = trimMessage(draft.string), files = files, records = draft.liveRecords(), model = model, runtimeMode = draft.runtimeMode ?: defaults.runtimeMode, plan = draft.plan == true,
            place = target.copy(branch = target.branch ?: if (target.newWorktree) defaultBranch else null), ways = draft.ways,
        )
        val title = titleSeed(message.text, files.map { dev.mako.vita.protocol.Attachment(if (it.image) "image" else "file", it.id, it.name, it.mimeType) })
        val chat = Route.Thread(target.environmentId, threadId, title)
        graph.drafts.leadsTo = chat
        try {
            // Its chat opens as soon as it is kept, and says itself what it waits for. Nothing that happens to this page meanwhile stops that.
            withContext(NonCancellable) {
                // A computer that this start of the app has not reached yet settles the model when the task goes out.
                graph.outbox.send(target.environmentId, threadId, if (model != null) message else message.copy(
                    model = draft.model, lastModel = lasts[connection.id], unsettled = true,
                ))
                ComposerPrefs.count(graph.prefs, model)
                keep(target, model, message.text)
                Haptics.commit(view)
                lift.send(message.messageId, dock.words, stay = true)
                navigator.replace(chat)
                // The text stays on the screen that fades out, but is no draft any more.
                graph.drafts.release(key)
            }
        } catch (error: IOException) {
            draft.notice = error.message
            starting = false
        } finally {
            graph.drafts.leadsTo = null
        }
    }

    val git = remember(connection, project, cwd) {
        val identity = project?.repositoryIdentity
        ComposerPlace(connection, null, project?.id, cwd, if (identity?.owner != null && identity.name != null) "${identity.owner}/${identity.name}" else identity?.displayName)
    }
    fun folder() = navigator.sheet { close -> WorkSheet(connection, project ?: return@sheet, draft, isGit, repositories, status, defaultBranch, close) }
    fun machine() = navigator.sheet { close ->
        val now = projectNow()
        MachineSheet(all, draft.place?.environmentId ?: connection.id, now, if (now?.isScratch == true) ({ takesTask(it) }) else null) { host ->
            toMachine(host)
            close()
        }
    }
    fun later() = navigator.sheet { close -> LaterSheet(connection.saved.label, online, draft.later, laterProblem, { draft.later = it }, close) }

    fun begin(kind: StartKind) = navigator.sheet { close ->
        forge.StartSheet(kind, place?.environmentId, place?.projectId, { from ->
            val host = all.find { it.id == from.environmentId }
            val target = host?.shell?.value?.projects?.get(from.projectId)
            if (host != null && target != null) move(host, target)
            draft.mention(from.record)
            folderBefore = draft.place?.let { WireJson.encodeToString(TaskPlace.serializer(), it) }
            if (from.pullRequest != null) draft.place = draft.place?.copy(pullRequest = from.pullRequest, newWorktree = false, worktreePath = null, branch = null, switchTo = null, repositories = null, fromRemote = false, branchChosen = true)
        }, close)
    }

    val group = place?.group?.let { chosen ->
        remember(chosen, shell.threads) { chosen.current(shell.threads.values) }
    }
    val agent = catalog.provider(selection?.instanceId)
    val words = folderWords(place, project, isGit, status, defaultBranch)
    val began = draft.later?.let { moment(java.time.Instant.ofEpochMilli(it).toString()).orEmpty() }
    val rows = listOfNotNull(
        (if (project == null) stringResource(R.string.composer_choose_a_project) else if (project.isScratch) stringResource(R.string.composer_no_project) else project.title).let { title ->
            SetupRow(stringResource(R.string.composer_project), title, short(title, 24), if (project == null || project.isScratch) null else ({ ProjectTile(connection.id, project, 23.dp) })) { chooseProject() }
        },
        if (project == null || project.isScratch) null else SetupRow(stringResource(if (place?.pullRequest != null || isGit && (place?.worktreePath == null || place.branch != null)) R.string.composer_branch_row else R.string.composer_folder_2), words.value, short(words.short, 30)) { folder() },
        if (all.size < 2) null else SetupRow(stringResource(R.string.composer_computer_2), if (online) connection.saved.label else stringResource(R.string.composer_computer_away, connection.saved.label), short(connection.saved.label, 20)) { machine() },
        (began ?: if (online) stringResource(R.string.composer_now) else stringResource(R.string.composer_when_back, connection.saved.label)).let { SetupRow(stringResource(R.string.composer_start_row), it) { later() } },
    )
    val canSkill = agent?.skills.orEmpty().any { it.usable }
    val sent by graph.prefs.state(ComposerPrefs.sentPrompts)
    val starts = listOfNotNull(
        if (forge.canStart(StartKind.PullRequest, place?.environmentId, place?.projectId)) Start(stringResource(R.string.composer_start_pull), Icons.PullRequest) { begin(StartKind.PullRequest) } else null,
        if (forge.canStart(StartKind.Issue, place?.environmentId, place?.projectId)) Start(stringResource(R.string.composer_start_issue), Icons.Issue) { begin(StartKind.Issue) } else null,
        if (sent.isNotEmpty() || (online && project != null)) Start(stringResource(R.string.composer_start_prompt), Icons.Clock) {
            navigator.sheet { close -> PromptSheet(sent, place, { if (draft.blank) draft.setText(it) else draft.insert(it) }, close) }
        } else null,
        if (canSkill) Start(stringResource(R.string.composer_start_skill), ComposerIcons.Skill, sign = "$") else null,
        if (cwd != null && online) Start(stringResource(R.string.composer_browse_files), Icons.Folder) { navigator.open(Route.Files(connection.id, cwd, taskDraftKey = draft.key)) } else null,
        if (cwd != null && online && status?.isRepository == true) Start("Git", Icons.Branch) { navigator.sheet { close -> GitSheet(GitTarget(connection, cwd, null, project?.id), close) } } else null,
    )
    val ready = !starting && switching == null
    // Nobody has worked in this project yet.
    val fresh = remember(project, shell.threads) { project != null && !project.isScratch && shell.threads.values.none { it.projectId == project.id } }
    TaskCard(Help.of(draft, graph.smart, null).turn) { compact ->
        // The card composes its field during measurement. Request focus from the same
        // composition once the draft is ready, without reopening the keyboard on resize.
        if (begun) LaunchedEffect(key) {
            graph.drafts.awaitLoaded()
            if (draft.place != null || key.startsWith("task:idea-")) focus.requestFocus()
        }
        MessageComposer(
            draft, git, catalog, selection, null, mode, draft.plan == true,
            primary = if (draft.later != null) Primary.Later else if (online && draft.importing == 0) Primary.Send else Primary.Queue, idle = null, canSend = ready,
            placeholder = stringResource(R.string.composer_what_should_happen),
            commands = setOf(Command.Model, Command.Plan, Command.Wrapped), readOnly = starting, focus = focus, dock = dock,
            onPrimary = { _, _ -> scope.launch { start() } }, onCommand = {},
            defaults = RunDefaults(defaults.runtimeMode ?: "full-access", false, usual, Applies.Task) { draft.runtimeMode = null; draft.plan = null },
            onModel = { draft.model = it }, onMode = { draft.runtimeMode = it }, onPlan = { draft.plan = it }, onLater = { later() },
            primaryName = began?.let { stringResource(R.string.composer_plan_for, it) },
            task = TaskBox(rows, starts, compact, ready, destinationOf(project, place, isGit, status?.branch, defaultBranch, connection.saved.label)) {
                Column(Modifier.noticeArea(reserveSetup = !compact).padding(top = 6.dp)) {
                    val (failures, hints) = draft.notes.partition { it.failure }
                    if (failures.isNotEmpty() && !starting) NotStarted(failures.joinToString("\n\n") { it.text }) {
                        draft.notes = hints
                        runCatching { focus.requestFocus() }
                    }
                    if (hints.isNotEmpty()) StatusLine(hints.joinToString("\n\n") { it.text }, color = Vita.colors.ink, urgent = true, maxLines = Int.MAX_VALUE, onDismiss = { draft.notes = failures })
                    clone?.let { CloneLine(it, connection) { navigator.confirm(Language.resources.getString(R.string.composer_remove_2, project?.title.orEmpty()), Language.resources.getString(R.string.composer_it_leaves_the_project_list_files_that, connection.saved.label), Language.resources.getString(R.string.composer_remove_3)) { scope.launch { removeProject(connection, it.projectId); draft.place = null } } } }
                    if (group != null) {
                        val label = if (config?.threadGroupsEnabled == false) R.string.composer_group_off else R.string.composer_group_in
                        StatusLine(stringResource(label, group.name), stringResource(R.string.composer_remove_3)) {
                            draft.place = draft.place?.copy(group = null)
                        }
                    }
                    if (lost && place == null) StatusLine(stringResource(R.string.composer_project_is_gone), color = Vita.colors.ink)
                    if (!online) StatusLine(stringResource(R.string.composer_keep_open, connection.saved.label))
                    else if (block != null && !starting && place != null && (must || catalog.providers.isNotEmpty())) StatusLine(block, color = Vita.colors.ink)
                    if (!compact && ready && fresh && draft.blank) TaskIdeas {
                        draft.setText(it)
                        runCatching { focus.requestFocus() }
                    }
                    if (compact) SetupLine(rows, ready)
                }
            },
        )
    }
}

/**
 * On short screens the project picker scrolls with the notices. If even one line and
 * the controls won't fit, start at Send and let the whole form scroll into view.
 */
@Composable
private fun TaskCard(turn: PolishState?, content: @Composable (Boolean) -> Unit) = DockCard(turn) {
    BoxWithConstraints {
        val scroll = rememberScrollState()
        val compact = maxHeight < 280.dp
        val frame = if (maxHeight >= 180.dp) Modifier else Modifier
            .softEnds(Vita.colors.sheet, size = 14.dp, before = { (scroll.maxValue - scroll.value).toFloat() }, after = { scroll.value.toFloat() })
            .verticalScroll(scroll, reverseScrolling = true)
            .heightIn(max = 196.dp)
        Box(frame) { content(compact) }
    }
}

/** A thread its computer refused to start. Nothing is lost: the message is still in the field below, ready to be changed and sent again. */
@Composable
private fun NotStarted(reason: String, onDismiss: () -> Unit) = Column(Modifier.semantics { liveRegion = LiveRegionMode.Assertive }) {
    StatusLine(stringResource(R.string.composer_not_started), color = Vita.colors.ink, onDismiss = onDismiss)
    StatusLine("$reason\n${stringResource(R.string.composer_not_started_kept)}", color = Vita.colors.rose, maxLines = Int.MAX_VALUE)
}

internal class Clone(val projectId: String, val phase: String, val stage: String?, val percent: Long?, val stalled: Boolean, val error: String?)

@Composable
internal fun rememberClone(connection: EnvironmentConnection, projectId: String?): Clone? {
    val owner = LocalLifecycleOwner.current
    val clone by produceState<Clone?>(null, connection.id, projectId, owner) {
        value = null
        if (projectId == null || connection.descriptor.value?.has("projectCloneTracking") != true) return@produceState
        // Each time it begins with all clones there are, so whoever comes back sees how far it is.
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                connection.follow("subscribeProjectClones").collect { list ->
                    value = list.arr().orEmpty().mapNotNull { it.obj() }.find { it["projectId"].str() == projectId }?.let {
                        Clone(projectId, it["phase"].str() ?: "running", it["stage"].str(), it["percent"].long(), it["stalled"].toString() == "true", it["error"].str())
                    }?.takeIf { it.phase != "done" }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: RpcException) {
                value = null
            }
        }
    }
    return clone
}

@Composable
private fun CloneLine(clone: Clone, connection: EnvironmentConnection, onRemove: () -> Unit) {
    val scope = rememberCoroutineScope()
    fun act(method: String) = scope.launch { runCatching { connection.call(method, buildJsonObject { put("projectId", clone.projectId) }) } }
    if (clone.phase == "running") {
        val share = clone.percent?.let { percent(it / 100f) }
        val words = when (clone.stage) {
            "resolving" -> if (share == null) stringResource(R.string.composer_unpacking) else stringResource(R.string.composer_unpacking_2, share)
            "checkout" -> if (share == null) stringResource(R.string.composer_writing_files) else stringResource(R.string.composer_writing_files_2, share)
            "connecting" -> stringResource(R.string.composer_connecting)
            else -> if (share == null) stringResource(R.string.composer_cloning_3) else stringResource(R.string.composer_cloning_4, share)
        }
        StatusLine(if (clone.stalled) "$words\n" + stringResource(R.string.composer_git_has_been_quiet_for_a_while) else words, stringResource(R.string.composer_cancel)) { act("projectClone.cancel") }
    } else {
        StatusLine(if (clone.phase == "cancelled") stringResource(R.string.composer_cloning_was_cancelled) else stringResource(R.string.composer_cloning_failed_2, clone.error.orEmpty()), stringResource(R.string.composer_try_again_2), Vita.colors.rose, onDismiss = onRemove) { act("projectClone.retry") }
    }
}

internal suspend fun removeProject(connection: EnvironmentConnection, projectId: String) = runCatching {
    connection.call("projects.mutate", buildJsonObject { put("type", "project.delete"); put("commandId", UUID.randomUUID().toString()); put("projectId", projectId) })
}
