package dev.mako.vita.code.review.pull

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.error
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.diagnosticLines
import dev.mako.vita.code.data.settings
import dev.mako.vita.code.review.Answer
import dev.mako.vita.code.review.PendingAct
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.ReviewStore
import dev.mako.vita.code.review.ask
import dev.mako.vita.code.review.attempt
import dev.mako.vita.code.review.begin
import dev.mako.vita.code.review.chooseReviewDraft
import dev.mako.vita.code.review.confirmed
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.has
import dev.mako.vita.code.review.may
import dev.mako.vita.code.review.of
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.rememberAnswer
import dev.mako.vita.code.review.request
import dev.mako.vita.code.review.review
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.PullPart
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.WhileSeen
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.play.How
import dev.mako.vita.protocol.play.pullKey
import dev.mako.vita.protocol.pulls
import dev.mako.vita.protocol.review.Forge
import dev.mako.vita.protocol.review.LinkedThread
import dev.mako.vita.protocol.review.LinkedThreads
import dev.mako.vita.protocol.review.PullActivity
import dev.mako.vita.protocol.review.PullCheck
import dev.mako.vita.protocol.review.PullChecks
import dev.mako.vita.protocol.review.PullDetail
import dev.mako.vita.protocol.review.PullEntry
import dev.mako.vita.protocol.review.PullRef
import dev.mako.vita.protocol.review.PullStack
import dev.mako.vita.protocol.review.actionLabel
import dev.mako.vita.protocol.review.allowedMergeMethods
import dev.mako.vita.protocol.review.allowedVerdicts
import dev.mako.vita.protocol.review.canRun
import dev.mako.vita.protocol.review.checksInterval
import dev.mako.vita.protocol.review.mayComment
import dev.mako.vita.protocol.review.mayCommentOnLines
import dev.mako.vita.protocol.review.mayEdit
import dev.mako.vita.protocol.review.mayReact
import dev.mako.vita.protocol.review.mergeBlock
import dev.mako.vita.protocol.review.parsePullLink
import dev.mako.vita.protocol.review.pullCheckRecord
import dev.mako.vita.protocol.review.stackMerge
import dev.mako.vita.protocol.review.stillFailed
import dev.mako.vita.protocol.review.withChecks
import dev.mako.vita.protocol.str
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put

/** Which machine and project a pull request is read through. */
data class PullTarget(val environmentId: String, val ref: PullRef)

/**
 * A pull request saved from a machine that is gone or switched off moves to another one that has
 * the same repository. It stays while the machine is only reconnecting.
 */
@Composable
fun rememberPullTarget(environmentId: String, projectId: String, host: String?, repository: String, number: Int): PullTarget {
    val connections by LocalGraph.current.environments.connections.collectAsStateWithLifecycle()
    val all = connections.orEmpty()
    val wanted = PullTarget(environmentId, PullRef(projectId, host, repository, number))
    val own = all.find { it.id == environmentId }
    val links = all.associate { connection ->
        val link by connection.link.collectAsStateWithLifecycle()
        connection.id to link
    }
    val state = links[environmentId]
    if (own != null && state !is Link.Off && state !is Link.Blocked) return wanted
    val authority = host ?: own?.shell?.value?.projects?.get(projectId)?.repositoryIdentity?.canonicalKey?.substringBefore('/') ?: return wanted
    val key = "$authority/$repository".lowercase()
    for (other in all) {
        if (other.id == environmentId || links[other.id] != Link.Online) continue
        val project = other.shell.value.projects.values.find { it.repositoryIdentity?.canonicalKey?.lowercase() == key } ?: continue
        return PullTarget(other.id, PullRef(project.id, authority, repository, number))
    }
    return wanted
}

/**
 * Sends a tap on one reaction once those before it on the same one are answered. A computer works on all it is asked at the
 * same time, so of two sent together the first could be the last to count. Everything else goes on beside it. [thing] is the
 * pull request or the issue, and [then] hears on the main thread what went wrong, or null.
 */
internal fun Graph.sendReaction(thing: String, subject: String?, content: String, send: suspend () -> Unit, then: (String?) -> Unit) {
    val turn = ReviewStore.of(this).turn("reaction $thing ${subject.orEmpty()} $content")
    // The scope has many threads, and two taps could overtake each other on the way there. So they queue up where they are made.
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        turn.withLock {
            // From here on it is no work for the thread that was tapped on.
            yield()
            val problem = attempt(send)
            withContext(Dispatchers.Main) { then(problem) }
        }
    }
}

/** One pull request on screen: what is known about it and everything that can be done to it. */
@Stable
class PullModel(
    val target: PullTarget,
    val connection: EnvironmentConnection?,
    val online: Boolean,
    private val mayWrite: Boolean,
    private val mayRunAgents: Boolean,
    val detail: Answer<PullDetail>,
    val activity: Answer<PullActivity>,
    val stack: Answer<PullStack?>,
    val linked: Answer<LinkedThreads>,
    val pull: PullDetail?,
    val entry: PullEntry?,
    val stacks: Boolean,
    val canWatch: Boolean,
    private val running: MutableList<String>,
    private val graph: Graph,
    private val navigator: Navigator,
    private val scope: CoroutineScope,
    private val latest: () -> PullDetail? = { pull },
) {
    val ref: PullRef get() = target.ref
    val forge: Forge get() = Forge.of(pull?.provider ?: entry?.provider ?: connection?.shell?.value?.projects?.get(ref.projectId)?.repositoryIdentity?.provider)
    val url: String? get() = pull?.url ?: entry?.url
    val host: String get() = ref.host ?: url?.let { parsePullLink(it)?.host } ?: "github.com"
    val draftKey: String get() = ReviewStore.key(target.environmentId, ref)
    val busy: String? get() = running.firstOrNull()

    /** What was asked for and has not happened, for the page to say. */
    internal val pending: MutableList<PendingAct> get() = ReviewStore.of(graph).pending(draftKey)

    /** False while only a saved copy is there, which may be of an earlier version. */
    internal val current: Boolean get() = detail.fresh

    /** The version the computer itself says the pull request is at. What was kept from before, or is being asked again, may be older. */
    internal val freshHead: String? get() = pull?.headSha?.takeIf { online && detail.fresh && !detail.loading && detail.failure == null }

    val writes: Boolean get() = online && mayWrite
    val verdicts: List<String> get() = if (writes) pull?.let(::allowedVerdicts).orEmpty() else emptyList()
    val comments: Boolean get() = writes && pull?.let(::mayComment) == true
    val commentsOnLines: Boolean get() = writes && pull?.let(::mayCommentOnLines) == true
    val edits: Boolean get() = writes && pull?.let(::mayEdit) == true
    fun reacts(kind: String): Boolean = writes && pull?.let { mayReact(it, kind) } == true
    fun can(action: String): Boolean = writes && pull?.let { canRun(it, action) } == true
    val asksReviewers: Boolean get() = writes && pull?.let { it.state == "open" && it.capabilities.reviewers.request && it.viewerPermissions.requestReviewers } == true
    val labels: Boolean get() = writes && pull?.let { it.capabilities.labels == true && it.viewerPermissions.labels != false } == true
    val asksAgent: Boolean get() = !online || mayRunAgents
    internal val asksAboutComment: Boolean get() = asksAboutCheck && activity.confirmed
    internal val asksAboutCheck: Boolean get() = online && mayRunAgents && detail.confirmed &&
        (connection?.descriptor?.value?.capability("threadPullRequestLinkMode").str() != "multiple" || linked.confirmed || linked.failure != null)

    /** The merge method the project prefers, from the machine's settings. */
    val projectMethod: String? get() = defaultMergeMethod(connection?.config?.value.settings(), ref.projectId)

    /** The computer first forgets what it holds. [then] is for what else has to be read after that. */
    fun refresh(then: () -> Unit = {}) {
        scope.launch {
            connection?.let { machine -> attempt { machine.request("pullRequests.invalidate", buildJsonObject { put("reference", ref.json()) }) } }
            reread()
            then()
        }
    }

    fun reread() {
        detail.refresh()
        activity.refresh()
        stack.refresh()
        linked.refresh()
    }

    /** Runs a change once at a time and says what went wrong. One that [waits] follows those before it, any other is left out then. The pull request is read again either way. */
    fun change(name: String, method: String, payload: JsonElement, done: String? = null, waits: Boolean = false, onDone: (Boolean) -> Unit = {}) {
        val machine = connection ?: return onDone(false)
        if (running.isNotEmpty() && !waits) return
        running += name
        val label = when (name) {
            "description" -> say(R.string.review_edit_description)
            "maintainers" -> say(if (pull?.maintainerCanModify == true) R.string.review_maintainers_stop else R.string.review_maintainers_let)
            else -> actionLabel(name, forge)
        }
        val waiting = pending
        val act = waiting.begin(PendingAct(label, "${ref.repository.substringAfterLast('/')} #${ref.number}  ·  ${machine.saved.label}"))
        // It is sent to its end, also when the page is left meanwhile.
        graph.scope.launch {
            try {
                ReviewStore.of(graph).turn(draftKey).withLock {
                    if (!act.send()) return@withLock onDone(false)
                    val problem = attempt { machine.request(method, payload) }
                    if (problem != null) act.fail(problem)
                    if (problem != null) navigator.toast(problem) else if (done != null) navigator.toast(done)
                    if (problem == null) ReviewStore.of(graph).pullChanges++
                    onDone(problem == null)
                    reread()
                }
            } finally {
                running.remove(name)
                if (act.stage != PendingAct.Stage.Failed) waiting.remove(act)
            }
        }
    }

    fun run(action: String, vararg extra: Pair<String, JsonElement?>, done: String? = null) =
        change(action, "pullRequests.runAction", ref.json("action" to JsonPrimitive(action), *extra), done)

    /** A confirmation can outlive the detail that opened it. Recheck the latest host rules on submit too. */
    internal fun mergeProblem(method: String, head: String?, whenReady: Boolean): String? {
        val latest = detail.value ?: pull ?: return say(R.string.review_changed_meanwhile)
        if (!whenReady) mergeBlock(latest, writes, forge)?.let { return it }
        if (!writes || !canRun(latest, if (whenReady) "enable-auto-merge" else "merge") ||
            method !in allowedMergeMethods(latest) || latest.headSha != head ||
            latest.mergeQueue != null || latest.autoMergeEnabled == true ||
            (!whenReady && latest.reviewDecision in listOf("changes-requested", "review-required"))
        ) return say(R.string.review_changed_meanwhile)
        return stackBlock
    }

    /** The head on screen goes with a merge, so a newer one is refused instead of merged unseen. */
    fun merge(method: String, headSha: String?, whenReady: Boolean = false) {
        val pull = pull ?: return
        mergeProblem(method, headSha, whenReady)?.let {
            navigator.toast(it)
            return
        }
        val stack = stack.value
        val together = stack != null && stackActions
        val plan = stack?.let { stackMerge(it, pull.number) }
        if (pull.checks.any { it.status == "success" } && pull.checks.all { it.status in setOf("success", "skipped", "neutral") }) pullKey(ref.json())?.let { graph.growth.note(it, How.Green) }
        run(
            if (whenReady) "enable-auto-merge" else "merge",
            "mergeMethod" to JsonPrimitive(method),
            "expectedHeadSha" to headSha?.let(::JsonPrimitive),
            "stackNumber" to if (together && (!whenReady || stackAuto)) JsonPrimitive(stack.number) else null,
            "expectedStackHeads" to if (together && (!whenReady || stackAuto)) JsonArray(plan!!.heads.map { (number, sha) -> buildJsonObject { put("number", number); put("headSha", sha) } }) else null,
            done = if (whenReady) null else say(R.string.review_merged_into, pull.baseBranch),
        )
    }

    fun cancelAutoMerge() {
        val stack = stack.value
        run("disable-auto-merge", "stackNumber" to if (stack != null && pull?.mergeQueue == null && stackActions && stackAuto) JsonPrimitive(stack.number) else null)
    }

    val stackActions: Boolean get() = stacks && pull?.capabilities?.stackActions == true
    val stackAuto: Boolean get() = pull?.capabilities?.stackAutoMerge == true

    /** What a stack puts in the way of merging, or null. */
    val stackBlock: String? get() {
        val pull = pull ?: return null
        val known = stack.value
        return when {
            known != null && !stackActions -> say(R.string.review_stack_no_merge)
            known != null && !stack.fresh -> say(R.string.review_stack_refresh)
            known != null -> stackMerge(known, pull.number).block
            stackActions && !stack.fresh -> if (stack.error != null) say(R.string.review_stack_failed) else say(R.string.review_stack_checking)
            else -> null
        }
    }

    /**
     * Opens a thread with this pull request attached and the task written out. Nothing is sent, so
     * the user can still change the words.
     */
    fun ask(task: String, thread: LinkedThread? = null, path: String? = null) {
        val pull = pull ?: return
        val machine = connection ?: return
        if (thread == null && online && !mayWrite) {
            navigator.toast(say(R.string.review_work_needs_write))
            return
        }
        scope.launch {
            graph.drafts.awaitLoaded()
            val id = UUID.randomUUID().toString()
            val draft = graph.drafts.open(if (thread != null) Drafts.thread(machine.id, thread.id) else Drafts.task(id))
            if (thread == null) draft.place = TaskPlace(machine.id, ref.projectId, newWorktree = true, branch = pull.headBranch, pullRequest = pull.url, branchChosen = true)
            val attached = draft.takeTask(task, pull, forge, path) { record ->
                if (pull.matchesPage()) graph.reviewSources.keep(machine, record, original())
            }
            if (!attached) {
                navigator.toast(say(R.string.review_message_full))
                return@launch
            }
            navigator.open(
                if (thread != null) Route.Thread(machine.id, thread.id, thread.title)
                else Route.NewThread(machine.id, ref.projectId, draftId = id),
            )
        }
    }

    private fun PullDetail.matchesPage(): Boolean =
        projectId == ref.projectId && repository.equals(ref.repository, true) && number == ref.number &&
            (ref.host == null || parsePullLink(url)?.host.equals(ref.host, true))

    private fun original() = Route.PullRequest(target.environmentId, ref.projectId, ref.repository, ref.number, host = host, fromContext = true)

    internal fun onOriginalPage() = detail.value?.matchesPage() == true

    private fun PullDetail.checkout() =
        TaskPlace(target.environmentId, ref.projectId, newWorktree = true, branch = headBranch, pullRequest = url, branchChosen = true)

    /** The picker can outlive a new push or a rerun. Check again after the user picks a chat. */
    internal fun investigate(menus: Menus, shown: PullDetail, check: PullCheck) {
        val machine = connection ?: return
        fun current() = asksAboutCheck && shown.matchesPage() && latest()?.stillFailed(shown, check) == true
        if (!current()) return navigator.toast(say(R.string.review_changed_meanwhile))
        val source = original()
        chooseReviewDraft(graph, machine, shown.checkout(), linked, navigator, scope, menus, null, say(R.string.review_check_prompt), source) { id ->
            if (!current()) return@chooseReviewDraft null
            machine.request("pullRequests.invalidate", buildJsonObject { put("reference", ref.json()) })
            val fresh = machine.ask("pullRequests.detail", ref.json("allowStale" to JsonPrimitive(false)), PullDetail.serializer())
            // Invalidation itself can start a background refresh, so compare values here. The
            // direct read above is authoritative even while the screen writes the same answer.
            if (!fresh.stillFailed(shown, check) || latest()?.stillFailed(shown, check) != true) {
                detail.refresh()
                return@chooseReviewDraft null
            }
            pullCheckRecord(fresh, id, check, diagnosticLines(check.description, 4).joinToString("\n"))
        }
    }

    internal fun askAboutComment(
        menus: Menus,
        origin: Origin,
        commentId: String,
        discussionId: String? = null,
        close: () -> Unit = {},
        record: (PullDetail, String) -> JsonObject?,
    ) {
        val machine = connection ?: return
        val read = detail.value ?: return
        val talk = activity.value ?: return
        val source = original().copy(part = PullPart.Activity, commentId = commentId, discussionId = discussionId)
        chooseReviewDraft(graph, machine, read.checkout(), linked, navigator, scope, menus, origin, say(R.string.review_help_comment), source, close) { id ->
            if (!detail.confirmed || detail.value != read || !activity.confirmed || activity.value != talk || !read.matchesPage()) null else record(read, id)
        }
    }

    fun react(subject: String?, content: String, on: Boolean, onDone: (Boolean) -> Unit) {
        val machine = connection ?: return
        val payload = ref.json("subjectId" to subject?.let(::JsonPrimitive), "content" to JsonPrimitive(content), "reacted" to JsonPrimitive(on))
        graph.sendReaction(draftKey, subject, content, { machine.request("pullRequests.setReaction", payload) }) { problem ->
            if (problem != null) navigator.toast(problem) else activity.refresh()
            onDone(problem == null)
        }
    }

    fun diff(path: String? = null, commit: String? = null, line: Int? = null, oldSide: Boolean = false) =
        Route.PullRequestDiff(target.environmentId, ref.projectId, ref.repository, ref.number, path, ref.host, commit, line, oldSide)
}

/** What a page has to catch up on after nobody saw it. */
private class Unseen {
    var missed = false
    var caughtUp = false
}

@Composable
fun rememberPull(target: PullTarget): PullModel {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val store = review()
    val connections by graph.environments.connections.collectAsStateWithLifecycle()
    val connection = connections?.find { it.id == target.environmentId }
    val online = connection.online()
    val payload = remember(target) { target.ref.json() }
    val detail = rememberAnswer(connection, "pullRequests.detail", payload, PullDetail.serializer())
    val activity = rememberAnswer(connection, "pullRequests.activity", payload, PullActivity.serializer())
    val known = detail.value
    val several = connection?.descriptor?.collectAsStateWithLifecycle()?.value?.capability("threadPullRequestLinkMode").str() == "multiple"
    val stacks = several && known?.capabilities?.stacks == true
    val stack = rememberAnswer(connection, "pullRequests.stack", payload, PullStack.serializer().nullable, enabled = stacks)
    val linked = rememberAnswer(connection, "pullRequests.linkedThreads", payload, LinkedThreads.serializer(), enabled = several && known != null, keep = false)

    var live by remember(target) { mutableStateOf<PullChecks?>(null) }
    var polls by remember(target) { mutableStateOf(true) }
    val pull = remember(known, live) { known?.withChecks(live) }
    val unseen = remember(target, connection?.id) { Unseen() }
    // Out of sight nobody listens for changes, so whatever they would have had read again is read on the way back.
    LifecycleStartEffect(target, connection?.id) {
        if (unseen.missed) {
            unseen.missed = false
            unseen.caughtUp = true
            detail.refresh()
            activity.refresh()
            linked.refresh()
        }
        onStopOrDispose {
            unseen.missed = true
            unseen.caughtUp = false
        }
    }
    LifecycleResumeEffect(target, connection?.id) {
        if (unseen.caughtUp) unseen.caughtUp = false else if (detail.fresh) detail.refresh()
        onPauseOrDispose { }
    }
    val owner = LocalLifecycleOwner.current
    if (connection.has("pullRequestChecks") && polls && online && pull?.state == "open") {
        LaunchedEffect(target, connection, checksInterval(pull.checks), owner) {
            // A window that stops may not compose once more, so this does not wait for that to end it.
            owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(checksInterval(pull.checks))
                    attempt {
                        val answer = connection!!.request("pullRequests.checks", payload)
                        if (answer.obj() == null) polls = false else live = dev.mako.vita.protocol.WireJson.decodeFromJsonElement(PullChecks.serializer(), answer)
                    }
                }
            }
        }
    }
    WhileSeen(connection, target) {
        val machine = connection ?: return@WhileSeen
        launch {
            runCatchingStream {
                machine.follow("pullRequests.subscribeRefreshes", buildJsonObject { put("scoped", true) }).collect { event ->
                    if (concerns(event, target.ref)) {
                        detail.refresh()
                        activity.refresh()
                    }
                }
            }
        }
        launch { runCatchingStream { machine.follow("pullRequests.subscribeLinkedThreadRefreshes").collect { linked.refresh() } } }
    }
    val running = remember(target) { store.running(ReviewStore.key(target.environmentId, target.ref)) }
    return PullModel(
        target, connection, online, connection.may(Scope.SourceControlWrite), connection.may(Scope.OrchestrationRead) && connection.may(Scope.OrchestrationOperate), detail, activity, stack, linked, pull,
        store.pulls[ReviewStore.key(target.environmentId, target.ref)], stacks, connection.has("threadPullRequestWatch"), running, graph, navigator, scope, { detail.value?.withChecks(live) },
    )
}

/** Whether a refresh event is about this pull request. One that names nothing is about everything. */
private fun concerns(event: JsonElement, ref: PullRef): Boolean {
    val scope = event.obj()?.get("scope").obj() ?: return true
    scope["reference"].obj()?.let { named ->
        return named["repository"].str().equals(ref.repository, true) && (named["number"] as? JsonPrimitive)?.content == ref.number.toString()
    }
    val repositories = scope["repositories"].arr()
    if (repositories != null) return repositories.any { it.obj()?.get("repository").str().equals(ref.repository, true) }
    val projects = scope["projectIds"].arr()?.mapNotNull { it.str() } ?: listOfNotNull(scope["projectId"].str())
    return projects.isEmpty() || ref.projectId in projects
}

/** The merge method set for a project, or else for its computer. Null, also as the project's own value, is the one used last. */
internal fun defaultMergeMethod(settings: JsonObject, projectId: String?): String? {
    val own = projectId?.let { settings["projectSettingsOverrides"].obj()?.get(it).obj() }?.takeIf { "pullRequestMergeMethod" in it }
    return (own ?: settings)["pullRequestMergeMethod"].str()
}
