package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Language
import dev.mako.vita.protocol.RequestKind
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.mako.vita.protocol.branchMatches
import dev.mako.vita.protocol.mergeBack
import kotlinx.serialization.json.putJsonObject
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.openLink
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.GitRef
import dev.mako.vita.protocol.GitStatus
import dev.mako.vita.protocol.GitStatusReducer
import dev.mako.vita.protocol.GitStep
import dev.mako.vita.protocol.PullRequestLink
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.asksBeforePushing
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.canWatch
import dev.mako.vita.protocol.pulls
import dev.mako.vita.protocol.branchName
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.quickStep
import dev.mako.vita.protocol.review.checkoutArgument
import dev.mako.vita.protocol.steps
import dev.mako.vita.protocol.pullChoices
import dev.mako.vita.protocol.str
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.put

/** One working copy, and the thread it belongs to when there is one. [part] marks one of several repositories in a thread. */
data class GitTarget(val connection: EnvironmentConnection, val cwd: String, val threadId: String?, val projectId: String?, val title: String? = null, val part: Boolean = false)

/** The live state of a working copy. Null until it is known. */
@Composable
fun rememberGitStatus(connection: EnvironmentConnection, cwd: String?, withFiles: Boolean = false, withRemote: Boolean = true): GitStatus? {
    val owner = LocalLifecycleOwner.current
    val status by produceState<GitStatus?>(null, connection.id, cwd, withFiles, owner) {
        value = null
        if (cwd == null) return@produceState
        // The connection can stay while the app is out of sight, and an agent at work changes files all the time.
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val reducer = GitStatusReducer()
            try {
                connection.follow("subscribeVcsStatus", buildJsonObject {
                    put("cwd", cwd)
                    if (!withFiles) put("omitWorkingTreeFiles", true)
                    if (!withRemote) put("includeRemote", false)
                }).collect { event -> event.obj()?.let(reducer::apply)?.let { value = it } }
            } catch (error: CancellationException) {
                throw error
            } catch (_: RpcException) {
                value = null
            }
        }
    }
    return status
}

/** Git work under way, by machine and folder, so every sheet that shows a folder agrees about it. */
private val running = MutableStateFlow<Map<String, String>>(emptyMap())

private fun GitTarget.key() = "${connection.id}/$cwd"

/** Runs commit, push or request on the app's own scope, so closing the sheet does not stop it. */
private fun GitTarget.run(graph: Graph, navigator: Navigator, action: String, status: GitStatus?, message: String? = null, files: List<String>? = null, newBranch: Boolean = false, onDone: (Boolean) -> Unit = {}) {
    if (key() in running.value) return
    fun say(words: String?) { running.value = if (words == null) running.value - key() else running.value + (key() to words) }
    say(if (action.startsWith("commit")) Language.resources.getString(R.string.composer_committing) else if (action == "push") Language.resources.getString(R.string.composer_pushing) else (status?.request ?: RequestKind.Pull).pick(Language.resources.getString(R.string.composer_creating_pr), Language.resources.getString(R.string.composer_creating_mr), Language.resources.getString(R.string.composer_creating_change_request)))
    graph.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
        var ok = false
        var told = false
        try {
            connection.stream("git.runStackedAction", buildJsonObject {
                put("actionId", UUID.randomUUID().toString())
                put("cwd", cwd)
                put("action", action)
                message?.trim()?.ifEmpty { null }?.let { put("commitMessage", it) }
                if (newBranch) put("featureBranch", true)
                if (!newBranch) status?.branch?.let { put("expectedBranch", it) }
                files?.let { all -> put("filePaths", buildJsonArray { all.forEach { add(JsonPrimitive(it)) } }) }
                threadId?.let { put("threadId", it) }
                projectId?.let { put("projectId", it) }
            }).collect { event ->
                val now = event.obj() ?: return@collect
                when (now["kind"].str()) {
                    "phase_started" -> say(now["label"].str())
                    "hook_started" -> say(Language.resources.getString(R.string.composer_running, now["hookName"].str().orEmpty()))
                    "action_failed" -> { told = true; navigator.toast(now["message"].str() ?: Language.resources.getString(R.string.composer_that_did_not_work)) }
                    "action_finished" -> {
                        ok = true
                        val toast = now["result"].obj()?.get("toast").obj()
                        val url = now["result"].obj()?.get("pr").obj()?.get("url").str()
                        navigator.toast(toast?.get("title").str() ?: Language.resources.getString(R.string.composer_done), if (url != null) Language.resources.getString(R.string.composer_view) else null) { if (url != null) openPull(navigator, graph, url) }
                        // A branch made on the way becomes the thread's branch.
                        val made = now["result"].obj()?.get("branch").obj()?.takeIf { it["status"].str() == "created" }?.get("name").str()
                        if (made != null && threadId != null) runCatching { connection.dispatch("thread.metadata.update") { put("threadId", threadId); put("branch", made) } }
                    }
                }
            }
        } catch (_: IOException) {
            navigator.toast(Language.resources.getString(R.string.composer_isnt_connected_check_there_whether_it, connection.saved.label))
        } catch (error: RpcException) {
            // The stream already said why before it ended.
            if (!told) navigator.toast(error.message ?: Language.resources.getString(R.string.composer_that_did_not_work))
        } finally {
            say(null)
            onDone(ok)
        }
    }
}

private val pullAddress = Regex("https?://[^/]+/(.+?)/(?:-/)?(?:pull|merge_requests|pulls)/(\\d+)")

private fun GitTarget.openPull(navigator: Navigator, graph: Graph, url: String) {
    val match = pullAddress.find(url)
    if (match != null && projectId != null) navigator.open(Route.PullRequest(connection.id, projectId, match.groupValues[1], match.groupValues[2].toInt()))
    else runCatching { graph.context.openLink(url) }
}

private fun GitTarget.pull(graph: Graph, navigator: Navigator) {
    if (key() in running.value) return
    running.value += key() to Language.resources.getString(R.string.composer_pulling)
    graph.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
        try {
            val answer = connection.call("vcs.pull", buildJsonObject { put("cwd", cwd) }).obj()
            navigator.toast(if (answer?.get("status").str() == "pulled") Language.resources.getString(R.string.composer_pulled, answer?.get("refName").str().orEmpty()) else Language.resources.getString(R.string.composer_already_up_to_date))
        } catch (_: IOException) {
            navigator.toast(Language.resources.getString(R.string.composer_isnt_connected, connection.saved.label))
        } catch (error: RpcException) {
            navigator.toast(error.message ?: Language.resources.getString(R.string.composer_could_not_pull))
        } finally {
            running.value -= key()
        }
    }
}

/** The next step for a working copy in one tap, for a thread's header. */
fun gitQuickStep(target: GitTarget, status: GitStatus?, graph: Graph, navigator: Navigator) {
    val step = status.quickStep(target.key() in running.value)
    act(target, status, step, graph, navigator)
}

private fun act(target: GitTarget, status: GitStatus?, step: GitStep, graph: Graph, navigator: Navigator) {
    if (step.blocked != null) return navigator.toast(step.blocked.orEmpty())
    if (step.kind != GitStep.Kind.ViewPull && !target.connection.scopes.value.allow(Scope.SourceControlWrite)) return navigator.toast(Language.resources.getString(R.string.composer_this_phone_may_not_change_git_on, target.connection.saved.label))
    when (step.kind) {
        GitStep.Kind.ViewPull -> status?.openPull?.let { target.openPull(navigator, graph, it.url) }
        GitStep.Kind.Pull -> target.pull(graph, navigator)
        GitStep.Kind.Hint -> Unit
        GitStep.Kind.Run -> {
            val action = step.action ?: return
            if (action == "commit") navigator.sheet { close -> CommitSheet(target, close = close) }
            else if (status != null && status.asksBeforePushing(action)) navigator.sheet { close -> DefaultBranchSheet(target, status, action, close) }
            else target.run(graph, navigator, action, status)
        }
    }
}

/** Everything about one working copy: how it stands, what to do next, and where to look. */
@Composable
fun GitSheet(target: GitTarget, close: () -> Unit) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val colors = Vita.colors
    val status = rememberGitStatus(target.connection, target.cwd)
    val link by target.connection.link.collectAsStateWithLifecycle()
    val shell by target.connection.shell.collectAsStateWithLifecycle()
    val scopes by target.connection.scopes.collectAsStateWithLifecycle()
    val config by target.connection.config.collectAsStateWithLifecycle()
    val busyMap by running.collectAsStateWithLifecycle()
    val busy = busyMap[target.key()]
    var refreshing by remember { mutableStateOf(false) }
    val thread = target.threadId?.let { shell.threads[it] }
    val may = scopes.allow(Scope.SourceControlWrite)

    val merge by produceState<Pair<String, String>?>(null, target.connection, target.threadId, thread?.lineage?.relationshipToParent) {
        value = null
        // Only a fork can go back, so only a fork's conversation is read for it.
        if (!target.part && target.threadId != null && thread?.lineage?.relationshipToParent == "fork") {
            target.connection.thread(target.threadId).map { it.mergeBack() }.distinctUntilChanged().collect { value = it }
        }
    }
    var merging by remember { mutableStateOf(false) }

    /** Hands what happened in this fork to the thread it came from, and goes there. */
    fun mergeBack(parent: String, run: String) = scope.launch {
        merging = true
        try {
            target.connection.dispatch("thread.merge_back") {
                put("createdBy", "user")
                put("creationSource", "mobile")
                put("sourceThreadId", target.threadId)
                put("targetThreadId", parent)
                putJsonObject("sourcePoint") { put("type", "run"); put("runId", run) }
            }
            close()
            navigator.open(Route.Thread(target.connection.id, parent, shell.threads[parent]?.title.orEmpty()))
        } catch (_: IOException) {
            navigator.toast(Language.resources.getString(R.string.composer_isnt_connected, target.connection.saved.label))
        } catch (error: RpcException) {
            navigator.toast(error.message ?: Language.resources.getString(R.string.composer_could_not_merge_back))
        } finally {
            merging = false
        }
    }

    fun refresh() = scope.launch {
        refreshing = true
        try {
            target.connection.call("vcs.refreshStatus", buildJsonObject { put("cwd", target.cwd) })
        } catch (_: IOException) {
            navigator.toast(Language.resources.getString(R.string.composer_isnt_connected, target.connection.saved.label))
        } catch (error: RpcException) {
            navigator.toast(error.message ?: Language.resources.getString(R.string.composer_could_not_refresh))
        } finally {
            refreshing = false
        }
    }

    Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(target.title?.takeIf { target.part || status?.isRepository == false } ?: status?.branch ?: if (status == null) "Git" else stringResource(R.string.composer_no_branch_checked_out), Vita.type.title, maxLines = 2)
                Text(busy ?: if (link != Link.Online && status == null) stringResource(R.string.composer_isnt_connected, target.connection.saved.label) else status?.summary ?: stringResource(R.string.composer_reading), Vita.type.small, color = colors.muted)
            }
            if (refreshing || busy != null) Box(Modifier.padding(12.dp)) { Dots() } else IconButton(Icons.Refresh, stringResource(R.string.composer_refresh), tint = colors.muted) { refresh() }
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
            val quick = status.quickStep(busy != null)
            if (quick.kind != GitStep.Kind.Hint) item("quick") {
                Button(quick.label, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), enabled = busy == null && (may || quick.kind == GitStep.Kind.ViewPull)) { act(target, status, quick, graph, navigator) }
            }
            if (!may) item("denied") { StatusLine(stringResource(R.string.composer_this_phone_may_not_change_git_on, target.connection.saved.label)) }
            if (status != null && status.isRepository) {
                items(status.steps(busy != null).filter { quick.kind == GitStep.Kind.Hint || it.label != quick.label }, key = { "step:${it.label}" }) { step ->
                    val counts = if (step.action == "commit" && status.changed) pluralStringResource(R.plurals.composer_files_2, status.fileCount, status.fileCount, status.added, status.removed) else if (step.action == "push" && status.ahead > 0) pluralStringResource(R.plurals.composer_commits, status.ahead, status.ahead) else null
                    PickRow(step.label, step.blocked ?: counts, false, enabled = step.blocked == null && (may || step.kind == GitStep.Kind.ViewPull)) { act(target, status, step, graph, navigator) }
                }
                if (status.behind > 0 && quick.kind != GitStep.Kind.Pull) item("pull") { PickRow(stringResource(R.string.composer_pull_latest), pluralStringResource(R.plurals.composer_commits_behind, status.behind, status.behind), false, enabled = may && busy == null) { target.pull(graph, navigator) } }
            }
            if (target.threadId == null && !target.part) item("later") {
                Text(stringResource(R.string.composer_changes_and_a_terminal_open_after_the), Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = colors.muted)
            }
            merge?.let { (parent, run) ->
                item("merge") {
                    PickRow(stringResource(R.string.composer_merge_back_to_source), shell.threads[parent]?.title, false, enabled = scopes.allow(Scope.OrchestrationOperate) && link == Link.Online && !merging) { mergeBack(parent, run) }
                }
            }
            if (target.threadId != null) {
                item("review") { PickRow(stringResource(R.string.composer_review_changes), null, false) { close(); navigator.open(Route.Review(target.connection.id, target.threadId)) } }
                if (status?.isRepository == true) item("branches") { PickRow(stringResource(R.string.composer_branches_and_worktrees), null, false) { navigator.sheet { done -> BranchesSheet(target, done) } } }
                item("link") { PickRow(stringResource(R.string.composer_link_a_pull_request), null, false, enabled = scopes.allow(Scope.OrchestrationOperate)) { navigator.sheet { done -> LinkPullSheet(target, done) } } }
                val links = thread?.pullChoices.orEmpty()
                if (links.isNotEmpty()) {
                    item("linked") { Text(stringResource(R.string.composer_linked), Vita.type.label, Modifier.padding(start = 24.dp, top = 20.dp, bottom = 4.dp), color = colors.muted) }
                    items(links, key = { "pull:${it.url}" }) { one ->
                        val state = one.snapshot?.let { pullState(it.state, it.isDraft) }?.ifEmpty { null }
                        val canChange = config != null && link == Link.Online && scopes.allow(Scope.OrchestrationOperate) &&
                            !one.host.isNullOrBlank() && one in thread?.pulls.orEmpty()
                        val title = "#${one.number} ${one.snapshot?.title.orEmpty()}".trim()
                        val watching = if (one.watch != null) stringResource(R.string.composer_pr_watching) else null
                        PickRow(title, listOfNotNull(state, watching, one.repository).joinToString(" · "), false, trailing = if (!canChange) null else ({
                            IconButton(Icons.More, stringResource(R.string.composer_prompt_more, title)) {
                                navigator.sheet { done -> PullActions(target, one, done) }
                            }
                        })) {
                            close()
                            navigator.open(Route.PullRequest(target.connection.id, one.projectId ?: target.projectId.orEmpty(), one.repository, one.number, one.snapshot?.title.orEmpty()))
                        }
                    }
                }
            }
            if (target.projectId != null && !target.part) item("repositories") { ThreadRepositories(target) }
            item("path") { SelectionContainer { Text(target.cwd, Vita.type.code, Modifier.padding(horizontal = 24.dp, vertical = 16.dp), color = colors.faint, maxLines = 3) } }
        }
    }
}

@Composable
private fun CommitSheet(target: GitTarget, before: String = "", without: Set<String> = emptySet(), close: () -> Unit) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val colors = Vita.colors
    val status = rememberGitStatus(target.connection, target.cwd, withFiles = true)
    var message by rememberSaveable(target.cwd) { mutableStateOf(before) }
    // What was left out, so files that change while the sheet is open join the commit.
    var left by rememberSaveable(target.cwd, stateSaver = androidx.compose.runtime.saveable.listSaver<Set<String>, String>({ it.toList() }, { it.toSet() })) { mutableStateOf(without) }
    val files = status?.files.orEmpty()
    val chosen = files.filter { it.path !in left }

    fun commit(newBranch: Boolean) {
        val all = chosen.size == files.size
        target.run(graph, navigator, "commit", status, message, if (all) null else chosen.map { it.path }, newBranch) { done ->
            // A failed commit brings its message and its files back instead of asking for them again.
            if (!done) navigator.sheet { again -> CommitSheet(target, message, left, again) }
        }
        close()
    }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 16.dp)) {
        Text(stringResource(R.string.composer_commit), Vita.type.title, Modifier.padding(horizontal = 24.dp))
        if (status?.isDefault == true) Text(stringResource(R.string.composer_you_are_on_the_default_branch, status.branch.orEmpty()), Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 4.dp), color = colors.amber)
        TextBox(message, { message = it }, stringResource(R.string.composer_leave_empty_to_have_it_written_for), Modifier.padding(horizontal = 12.dp, vertical = 12.dp), singleLine = false)
        when {
            status == null -> Box(Modifier.padding(24.dp)) { Dots() }
            files.isEmpty() -> Text(stringResource(R.string.composer_nothing_to_commit), Vita.type.body, Modifier.padding(24.dp), color = colors.muted)
            else -> {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(pluralStringResource(R.plurals.composer_of_files, files.size, chosen.size, files.size), Vita.type.label, Modifier.weight(1f), color = colors.muted)
                    Text(if (chosen.size == files.size) stringResource(R.string.composer_select_none) else stringResource(R.string.composer_select_all), Vita.type.label, Modifier.touchRow(inset = 0.dp) { left = if (chosen.size == files.size) files.mapTo(HashSet()) { it.path } else emptySet() }.padding(horizontal = 12.dp, vertical = 14.dp))
                }
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(files, key = { it.path }, contentType = { "file" }) { file ->
                        PickRow(file.path.substringAfterLast('/'), file.path.substringBeforeLast('/', "").ifEmpty { null }, file.path !in left, path = true, trailing = {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (file.added > 0) Text("+${file.added}", Vita.type.small, color = colors.mint)
                                if (file.removed > 0) Text("−${file.removed}", Vita.type.small, color = colors.rose)
                            }
                        }) { left = if (file.path in left) left - file.path else left + file.path }
                    }
                }
                Button(if (chosen.size == files.size) stringResource(R.string.composer_commit_changes) else pluralStringResource(R.plurals.composer_commit_files, chosen.size, chosen.size), Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 12.dp), enabled = chosen.isNotEmpty()) { commit(false) }
                Button(stringResource(R.string.composer_commit_on_a_new_branch), Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 8.dp), Tone.Quiet, chosen.isNotEmpty()) { commit(true) }
            }
        }
    }
}

/** The shared branch is everyone's, so pushing to it is said out loud first. */
@Composable
private fun DefaultBranchSheet(target: GitTarget, status: GitStatus, action: String, close: () -> Unit) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(top = 8.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.composer_push_straight_to, status.branch.orEmpty()), Vita.type.title)
        Text(stringResource(R.string.composer_is_the_default_branch_so_others_get, status.branch.orEmpty()), Vita.type.body, Modifier.padding(bottom = 12.dp), color = Vita.colors.muted)
        Button(stringResource(R.string.composer_use_a_new_branch), Modifier.fillMaxWidth()) { close(); target.run(graph, navigator, action, status, newBranch = true) }
        Button(stringResource(R.string.composer_go_on_with, status.branch.orEmpty()), Modifier.fillMaxWidth(), Tone.Quiet) { close(); target.run(graph, navigator, action, status) }
    }
}

@Composable
private fun BranchesSheet(target: GitTarget, close: () -> Unit) {
    val navigator = LocalNavigator.current
    val colors = Vita.colors
    val answering = rememberAnswering(target.connection, "branches/${target.cwd}")
    val status = rememberGitStatus(target.connection, target.cwd)
    var name by rememberSaveable { mutableStateOf("") }
    var refs by remember { mutableStateOf<List<GitRef>?>(null) }
    var next by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(target.cwd) {
        try {
            val page = listRefs(target.connection, target.cwd, local = true)
            refs = page.refs
            next = page.next
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            refs = emptyList()
            answering.problem = Language.resources.getString(R.string.composer_the_branches_could_not_be_read)
        }
    }

    suspend fun move(branch: String, worktree: String?) {
        if (target.threadId != null) target.connection.dispatch("thread.metadata.update") {
            put("threadId", target.threadId)
            put("branch", branch)
            if (worktree != null) put("worktreePath", worktree)
        }
    }

    fun switch(ref: String) = answering.run("switch") {
        target.connection.call("vcs.switchRef", buildJsonObject { put("cwd", target.cwd); put("refName", ref) })
        move(ref, null)
        navigator.toast(Language.resources.getString(R.string.composer_is_checked_out_now, ref))
        close()
    }

    val wanted = branchName(name)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 12.dp)) {
        Text(stringResource(R.string.composer_branches), Vita.type.title, Modifier.padding(horizontal = 24.dp))
        TextBox(name, { name = it }, stringResource(R.string.composer_new_branch), Modifier.padding(horizontal = 12.dp, vertical = 12.dp))
        if (wanted.isNotEmpty()) ButtonPair(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            back = { place ->
                Button(stringResource(R.string.composer_in_a_worktree), place, Tone.Quiet, answering.busy == null && status?.branch != null) {
                    answering.run("worktree") {
                        val made = target.connection.call("vcs.createWorktree", buildJsonObject {
                            put("cwd", target.cwd)
                            put("refName", status?.branch)
                            put("newRefName", wanted)
                            put("path", JsonNull)
                        }).obj()?.get("worktree").obj()
                        move(made?.get("refName").str() ?: wanted, made?.get("path").str())
                        navigator.toast(Language.resources.getString(R.string.composer_this_thread_works_in_its_own_worktree))
                        close()
                    }
                }
            },
            ahead = { place ->
                Button(stringResource(R.string.composer_create_here), place, enabled = answering.busy == null) {
                    answering.run("create") {
                        target.connection.call("vcs.createRef", buildJsonObject { put("cwd", target.cwd); put("refName", wanted); put("switchRef", true) })
                        move(wanted, null)
                        navigator.toast(Language.resources.getString(R.string.composer_is_checked_out_now, wanted))
                        close()
                    }
                }
            },
        )
        answering.problem?.let { StatusLine(it, color = colors.rose, urgent = true) }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
            if (refs == null) item("loading") { Box(Modifier.padding(24.dp)) { Dots() } }
            items(refs.orEmpty().filter { name.isBlank() || branchMatches(it.name, name) }, key = { "branch:${it.name}" }) { ref ->
                val away = ref.worktree != null && !ref.current && ref.worktree != target.cwd
                PickRow(ref.name, if (away) stringResource(R.string.composer_checked_out_in_another_worktree) else if (ref.default) stringResource(R.string.composer_default) else null, ref.current, enabled = !away && answering.busy == null) { if (!ref.current) switch(ref.name) }
            }
            val cursor = next
            if (cursor != null) item("more") {
                LaunchedEffect(cursor) { runCatching { listRefs(target.connection, target.cwd, cursor = cursor, local = true) }.getOrNull()?.let { refs = (refs.orEmpty() + it.refs).distinctBy { ref -> ref.name }; next = it.next } }
            }
        }
    }
}

@Composable
private fun PullActions(target: GitTarget, original: PullRequestLink, close: () -> Unit) {
    val id = target.threadId ?: return
    val host = original.host ?: return
    val shell by target.connection.shell.collectAsStateWithLifecycle()
    val config by target.connection.config.collectAsStateWithLifecycle()
    val scopes by target.connection.scopes.collectAsStateWithLifecycle()
    val link by target.connection.link.collectAsStateWithLifecycle()
    val descriptor by target.connection.descriptor.collectAsStateWithLifecycle()
    val canWatch = config?.capabilities?.get("threadPullRequestWatch").bool() ?: descriptor?.has("threadPullRequestWatch") ?: false
    val thread = shell.threads[id]
    val current = thread?.pulls?.firstOrNull {
        it.host == host && it.repository == original.repository && it.number == original.number
    }
    if (thread == null || current == null) {
        LaunchedEffect(Unit) { close() }
        return
    }
    val answering = rememberAnswering(target.connection, "pull/$id/$host/${current.repository}#${current.number}")
    val enabled = config != null && scopes.allow(Scope.OrchestrationOperate) && link == Link.Online && answering.busy == null
    fun change(action: String, watching: Boolean? = null) = answering.run(action) {
        target.connection.dispatch("thread.pull-request.$action") {
            put("threadId", id)
            put("host", host)
            put("repository", current.repository)
            put("number", current.number)
            if (watching != null) put("watching", watching)
        }
        close()
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
        Text("${current.repository} #${current.number}", Vita.type.title, Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        if (canWatch && thread.canWatch(current)) {
            val watched = current.watch != null
            PickRow(stringResource(if (watched) R.string.composer_pr_stop else R.string.composer_pr_watch), null, false,
                enabled = enabled, icon = if (watched) Icons.EyeOff else Icons.Eye) { change("watch", !watched) }
        }
        PickRow(stringResource(R.string.composer_pr_unlink), null, false, enabled = enabled, icon = Icons.Remove) { change("unlink") }
        if (answering.busy != null) Box(Modifier.padding(12.dp)) { Dots() }
        answering.problem?.let { Text(it, Vita.type.small, Modifier.padding(horizontal = 24.dp), color = Vita.colors.rose) }
    }
}

@Composable
private fun LinkPullSheet(target: GitTarget, close: () -> Unit) {
    val answering = rememberAnswering(target.connection, "link/${target.threadId}")
    val shell by target.connection.shell.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    val identity = target.projectId?.let { shell.projects[it] }?.repositoryIdentity
    val link = remember(text, identity) { pullLinkOf(text.trim(), identity?.webUrl, if (identity?.owner != null) "${identity.owner}/${identity.name}" else null, identity?.provider) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(top = 8.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.composer_link_a_pull_request), Vita.type.title, Modifier.padding(horizontal = 12.dp))
        TextBox(text, { text = it }, stringResource(R.string.composer_its_link_or_number))
        answering.problem?.let { Text(it, Vita.type.small, Modifier.padding(horizontal = 12.dp), color = Vita.colors.rose) }
        Button(if (answering.busy != null) stringResource(R.string.composer_linking) else stringResource(R.string.composer_link), Modifier.fillMaxWidth(), enabled = link != null && answering.busy == null) {
            val (found, host) = link ?: return@Button
            answering.run("link") {
                target.connection.dispatch("thread.pull-request.link") {
                    put("threadId", target.threadId)
                    target.projectId?.let { put("projectId", it) }
                    put("host", host)
                    put("repository", found.repository)
                    put("number", found.number)
                    put("url", found.url)
                    put("source", "manual")
                }
                close()
            }
        }
    }
}

private val wholePullAddress = Regex("https?://([^/]+)/(.+?)/(?:-/)?(?:pull|merge_requests|pulls)/(\\d+).*")
private val webHost = Regex("https?://([^/]+)")

internal fun pullLinkOf(typed: String, web: String?, repository: String?, provider: String?): Pair<PullRequestLink, String>? {
    val text = checkoutArgument(typed) ?: typed
    wholePullAddress.matchEntire(text)?.let { match ->
        val (host, name, number) = match.destructured
        return PullRequestLink(repository = name, number = number.toInt(), url = text.substringBefore('?').substringBefore('#')) to host
    }
    val number = text.removePrefix("#").removePrefix("!").toIntOrNull()?.takeIf { it > 0 } ?: return null
    if (web == null || repository == null) return null
    val url = web.trimEnd('/') + if (provider == "gitlab") "/-/merge_requests/$number" else "/pull/$number"
    return PullRequestLink(repository = repository, number = number, url = url) to (webHost.find(web)?.groupValues?.get(1) ?: return null)
}

/** The other repositories a thread touches, each with the same sheet as the main one. */
@Composable
private fun ThreadRepositories(target: GitTarget) {
    val navigator = LocalNavigator.current
    val colors = Vita.colors
    val answering = rememberAnswering(target.connection, "repositories/${target.cwd}")
    var round by remember { mutableStateOf(0) }
    var open by rememberSaveable { mutableStateOf(false) }
    val tracked by produceState(emptyList<Repository>(), target.projectId) { value = trackedRepositories(target.connection, target.projectId.orEmpty()) }
    // A thread with a worktree of its own has copies of the repositories it was given.
    val copies by produceState<Map<String, String>?>(null, target.cwd, round) {
        value = runCatching {
            target.connection.call("workspace.taskFolder", buildJsonObject { put("worktreePath", target.cwd) }).obj()?.get("taskFolder").obj()?.get("repositories").arr()?.mapNotNull { it.obj() }
                ?.associate { it["repositoryPath"].str().orEmpty() to it["worktreePath"].str().orEmpty() }
        }.getOrNull()
    }
    val others = tracked.filter { it.path != target.cwd }
    if (others.isEmpty()) return
    val states = others.associateWith { rememberGitStatus(target.connection, if (copies != null) copies?.get(it.path) else it.path, withRemote = false) }
    val used = others.filter { copies?.containsKey(it.path) == true || (copies == null && states[it]?.changed == true) }
    Column {
        Text(stringResource(R.string.composer_other_repositories), Vita.type.label, Modifier.padding(start = 24.dp, top = 20.dp, bottom = 4.dp), color = colors.muted)
        (if (open) others else used).forEach { one ->
            val at = if (copies != null) copies?.get(one.path) else one.path
            val state = states[one]
            val facts = if (at == null) stringResource(R.string.composer_not_part_of_this_thread_tap_to) else listOfNotNull(state?.branch, state?.takeIf { it.changed }?.let { pluralStringResource(R.plurals.composer_files_2, it.fileCount, it.fileCount, it.added, it.removed) }).joinToString(" · ").ifEmpty { null }
            PickRow(one.name, facts, false, enabled = answering.busy == null) {
                if (at != null) navigator.sheet { done -> GitSheet(target.copy(cwd = at, title = one.name, part = true), done) }
                else answering.run(one.path) {
                    target.connection.call("workspace.addTaskFolderRepository", buildJsonObject { put("threadId", target.threadId); put("repositoryPath", one.path) })
                    round++
                }
            }
        }
        answering.problem?.let { StatusLine(it, color = colors.rose, urgent = true) }
        if (others.size > used.size) Text(if (open) stringResource(R.string.composer_show_fewer) else pluralStringResource(R.plurals.composer_show_more, others.size - used.size, others.size - used.size), Vita.type.label, Modifier.fillMaxWidth().touchRow { open = !open }.padding(horizontal = 24.dp, vertical = 15.dp), color = colors.muted)
    }
}
