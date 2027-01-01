package dev.mako.vita.code.review.pull

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import dev.mako.vita.code.data.diagnosticLines
import dev.mako.vita.code.review.FromBar
import dev.mako.vita.code.review.Links
import dev.mako.vita.code.review.PickLine
import dev.mako.vita.code.review.PickPanel
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.Sure
import dev.mako.vita.code.review.addressStrip
import dev.mako.vita.code.review.ask
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.entry
import dev.mako.vita.code.review.grouped
import dev.mako.vita.code.review.of
import dev.mako.vita.code.review.pullState
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayCount
import dev.mako.vita.code.review.sayList
import dev.mako.vita.code.review.signOf
import dev.mako.vita.code.review.sure
import dev.mako.vita.code.review.visibleLinks
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.PullPart
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.ago
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Entry
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.menu.Page
import dev.mako.vita.code.ui.menu.Panel
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.protocol.kind
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.pull
import dev.mako.vita.protocol.review.LinkedThread
import dev.mako.vita.protocol.review.PullDetail
import dev.mako.vita.protocol.review.PullStack
import dev.mako.vita.protocol.review.Tone
import dev.mako.vita.protocol.review.actionLabel
import dev.mako.vita.protocol.review.allowedUpdateMethods
import dev.mako.vita.protocol.review.branchStanding
import dev.mako.vita.protocol.review.checkLabel
import dev.mako.vita.protocol.review.checkTone
import dev.mako.vita.protocol.review.checksStanding
import dev.mako.vita.protocol.review.failing
import dev.mako.vita.protocol.review.folded
import dev.mako.vita.protocol.review.mayAllowMaintainers
import dev.mako.vita.protocol.review.reviewStanding
import dev.mako.vita.protocol.review.sortedChecks
import dev.mako.vita.protocol.review.verdicts
import dev.mako.vita.protocol.status
import kotlinx.serialization.json.JsonPrimitive

// Work for an agent

/** The threads that already work on this pull request, without those that are hidden on this phone. */
private fun PullModel.threads(): List<LinkedThread> = connection?.visibleLinks(linked.value?.threads.orEmpty()).orEmpty()

private val LinkedThread.rests: Boolean get() = settled == true || archivedAt != null

/** Goes straight to the message box: of the one thread at work on this, or of a new one. Only several have to be told apart, right where it was touched. */
internal fun PullModel.askAct(name: String, task: String, bar: FromBar, enabled: Boolean = true, path: () -> String? = { null }) = DockAct(name, enabled, menu = { origin ->
    val threads = threads()
    val active = threads.filter { !it.rests }
    if (active.size < 2) ask(task, active.singleOrNull(), path())
    else bar.menus.open(
        Menu(
            MenuHead(say(R.string.review_which_thread)),
            groups = listOf(listOf(Act(say(R.string.review_new_thread), icon = Icons.NewThread) { ask(task, null, path()) }), threads.sortedBy { it.rests }.map { thread -> Act(thread.title, resting(thread), Icons.Threads) { ask(task, thread, path()) } }),
        ),
        origin,
    )
})

private fun resting(thread: LinkedThread): String? = if (thread.archivedAt != null) say(R.string.review_archived) else if (thread.settled == true) say(R.string.review_settled) else null

/** One task. Where threads already work on this, a page asks which of them, or a new one. */
private fun PullModel.taskEntry(task: String, name: String, path: String? = null, icon: String? = null): Entry {
    val threads = threads()
    if (threads.isEmpty()) return Act(name, icon = icon) { ask(task, null, path) }
    return Page(name, icon = icon) {
        listOf(listOf(Act(say(R.string.review_new_thread), icon = Icons.NewThread) { ask(task, null, path) }), threads.sortedBy { it.rests }.map { thread -> Act(thread.title, resting(thread), Icons.Threads) { ask(task, thread, path) } })
    }
}

internal fun agentPage(model: PullModel, path: String? = null): Page = Page(say(R.string.review_ask_agent), icon = Icons.Ask) {
    val pull = model.pull
    val open = pull?.state == "open"
    listOf(listOfNotNull(
        model.taskEntry("explain", say(R.string.review_explain), path, Icons.Tip),
        if (open) model.taskEntry("feedback", say(R.string.review_address_feedback), path, Icons.Comment) else null,
        if (open && pull?.mergeability == "conflicting") model.taskEntry("conflicts", say(R.string.review_resolve_conflicts), path, Icons.Merged) else null,
        if (open && model.canWatch) model.taskEntry("watch", say(R.string.review_watch), path, Icons.Eye) else null,
        model.taskEntry("ask", say(R.string.review_something_else), path, Icons.Ask),
    ))
}

// Menus

/** Everything that can be done with the pull request as a whole. */
internal fun pullMenu(model: PullModel, navigator: Navigator, context: Context, bar: FromBar, method: String?): Menu {
    val pull = model.pull
    val url = model.url
    val updated = pull?.updatedAt ?: model.entry?.updatedAt
    val head = MenuHead(
        pull?.title ?: model.entry?.title ?: "#${model.ref.number}", "${model.ref.repository.substringAfterLast('/')} #${model.ref.number}",
        aside = updated?.let { { Text(ago(it), Vita.type.small, color = Vita.colors.faint) } },
    )
    val strip = url?.let { addressStrip(it, model.forge.label, context, navigator) }.orEmpty()
    if (pull == null) return Menu(head, strip)
    fun action(name: String) = if (model.can(name)) sure(name, pull.number, model.forge).entry(danger = name == "close", icon = signOf(name)) { model.run(name) } else null
    val edits = listOfNotNull(
        if (model.edits) Act(say(R.string.review_title), icon = Icons.Title) { navigator.sheet { close -> EditSheet(model, EditWhat.Title, close) } } else null,
        if (model.edits) Act(say(R.string.review_description), icon = Icons.Lines) { navigator.sheet { close -> EditSheet(model, EditWhat.Body, close) } } else null,
        if (model.labels) Act(say(R.string.review_labels), pull.labels.takeIf { it.isNotEmpty() }?.let { all -> sayList(all.map { it.name }) }, Icons.Tag) { navigator.sheet { close -> LabelsSheet(model, close) } } else null,
        if (model.writes && mayAllowMaintainers(pull)) maintainers(model, pull) else null,
    )
    return Menu(
        head, strip,
        listOf(
            listOfNotNull(
                if (model.asksAgent) agentPage(model) else null,
                if (model.verdicts.isNotEmpty()) Act(say(R.string.review_write_review), icon = Icons.WriteReview) { bar.open { close -> ReviewSheet(model, close) } } else null,
                if (model.comments) Act(say(R.string.review_add_comment), icon = Icons.Comment) { bar.open { close -> CommentSheet(model, close) } } else null,
                if (model.asksReviewers) Act(say(R.string.review_request_review), icon = Icons.RequestReview) { navigator.sheet { close -> ReviewersSheet(model.connection!!, model.ref, pull, close) { model.reread() } } } else null,
                if (edits.isEmpty()) null else Page(say(R.string.review_edit), icon = Icons.Pencil) { listOf(edits) },
            ),
            listOfNotNull(
                if (model.can("enable-auto-merge") && model.stackBlock == null && method != null) Panel(say(R.string.review_merge_ready), icon = Icons.MergeLater) { close -> MergePanel(model, method, whenReady = true, close) } else null,
                if (model.can("disable-auto-merge")) (if (pull.mergeQueue != null) say(R.string.review_leave_queue) else actionLabel("disable-auto-merge", model.forge)).let { label ->
                    Sure(say(R.string.review_auto_merge_off, pull.number), null, label).entry(icon = Icons.MergeLater) { model.cancelAutoMerge() }
                } else null,
                action("ready"), action("draft"),
                action("reopen"),
                if (model.can("revert")) actionLabel("revert", model.forge).let { label -> Sure(say(R.string.review_revert_ask), say(R.string.review_revert_detail, pull.number), label).entry(icon = Icons.Revert) { model.run("revert", done = say(R.string.review_revert_created)) } } else null,
            ),
            listOfNotNull(
                action("close"),
                if (model.can("delete-branch")) say(R.string.review_delete_branch).let { label ->
                    Sure(say(R.string.review_delete_branch_ask, pull.headBranch), say(R.string.review_delete_branch_detail, pull.headRepositoryNameWithOwner ?: pull.repository, pull.number), label).entry(danger = true, icon = Icons.DeleteBranch) { model.run("delete-branch", done = say(R.string.review_branch_deleted)) }
                } else null,
            ),
        ),
    )
}

private fun maintainers(model: PullModel, pull: PullDetail): Entry {
    val on = pull.maintainerCanModify == true
    fun change() = model.change("maintainers", "pullRequests.update", model.ref.json("maintainerCanModify" to JsonPrimitive(!on)), if (on) say(R.string.review_maintainers_stopped) else say(R.string.review_maintainers_can))
    return if (on) Sure(say(R.string.review_maintainers_stop_ask), say(R.string.review_maintainers_stop_detail, pull.headBranch), say(R.string.review_maintainers_stop)).entry(icon = Icons.Person) { change() }
    else Sure(say(R.string.review_maintainers_ask), say(R.string.review_maintainers_detail, pull.repository, pull.headBranch), say(R.string.review_maintainers_let)).entry(icon = Icons.Person) { change() }
}

private fun toned(text: String, tone: Tone, colors: VitaColors) = buildAnnotatedString { withStyle(SpanStyle(colors.of(tone))) { append(text) } }

private fun signOf(tone: Tone): String = when (tone) { Tone.Good -> Icons.Check; Tone.Bad -> Icons.Close; else -> Icons.Clock }

/** More rows than this are looked through in a list with a search. */
private const val Many = 12

internal fun checksMenu(model: PullModel, pull: PullDetail, colors: VitaColors, navigator: Navigator, context: Context, menus: Menus? = null): Menu {
    val waiting = pull.workflowApprovalsRequired ?: 0
    val sorted = sortedChecks(pull.checks)
    val failed = sorted.filter { it.failing && it.placeholder != true && it.name.isNotBlank() }
    return Menu(
        MenuHead(say(R.string.review_checks), checksStanding(pull.checks, waiting).text),
        groups = listOf(
            sorted.let { if (it.size <= Many) it else it.filter { check -> checkTone(check.status) != Tone.Good && checkTone(check.status) != Tone.Plain }.take(Many - 4) }
                .map { check -> Act(check.name, toned(checkLabel(check.status), checkTone(check.status), colors), signOf(checkTone(check.status)), enabled = check.url != null, note = if (check.url == null) say(R.string.review_check_no_page) else null) { check.url?.let { Links.browse(context, it) } } },
            if (sorted.size <= Many) emptyList() else listOf(Panel(say(R.string.review_checks), grouped(sorted.size), Icons.List) { close ->
                var query by remember { mutableStateOf("") }
                val found = sorted.filter { folded(query.trim()) in folded(it.name) }
                PickPanel(query, { query = it }, say(R.string.review_search), empty = if (found.isEmpty()) say(R.string.review_nothing_matches) else null) {
                    items(found) { check -> PickLine(check.name, false, detail = checkLabel(check.status), tone = checkTone(check.status), enabled = check.url != null) { check.url?.let { close(); Links.browse(context, it) } } }
                }
            }),
            listOfNotNull(
                if (menus != null && failed.isNotEmpty() && pull.state == "open" && !pull.headSha.isNullOrBlank() && model.asksAboutCheck)
                    Page(say(R.string.review_investigate_check), icon = Icons.Ask) {
                        listOf(failed.map { check ->
                            Act(check.name, checkLabel(check.status), Icons.Close, note = diagnosticLines(check.description, 1).firstOrNull()) { model.investigate(menus, pull, check) }
                        })
                    } else null,
                if (pull.checks.any { it.failing } && pull.state == "open" && model.asksAgent) model.taskEntry("feedback", say(R.string.review_fix_checks), icon = Icons.Ask) else null,
                // These would run a stranger's code, so the question says so.
                if (model.can("approve-workflows")) Sure(sayCount(R.plurals.review_approve_runs_ask, waiting), say(R.string.review_approve_runs_detail), say(R.string.review_approve_workflows)).entry(sayCount(R.plurals.review_approve_runs, waiting), icon = Icons.Ready) { model.run("approve-workflows", done = say(R.string.review_workflows_approved)) } else null,
                if (model.forge.kind == "github") Act(say(R.string.review_open_checks), icon = Icons.Globe) { Links.browse(context, pull.url.trimEnd('/') + "/checks") } else null,
            ),
        ),
    )
}

internal fun reviewsMenu(model: PullModel, pull: PullDetail, colors: VitaColors, navigator: Navigator, context: Context): Menu {
    val activity = model.activity.value
    val said = verdicts(activity)
    val waiting = (activity?.reviewers ?: pull.reviewers).filter { reviewer -> said.none { it.author?.login.equals(reviewer.login, true) && it.state != "COMMENTED" } }
    fun talk(url: String?) = navigator.open(Route.PullRequest(model.target.environmentId, model.ref.projectId, model.ref.repository, model.ref.number, pull.title, model.ref.host, url, PullPart.Activity))
    return Menu(
        MenuHead(say(R.string.review_reviews), reviewStanding(pull, activity).text),
        groups = listOf(
            said.map { verdict ->
                val (word, tone) = when (verdict.state) {
                    "APPROVED" -> if (verdict.outdated) R.string.review_approved_outdated to Tone.Plain else R.string.review_approved to Tone.Good
                    "CHANGES_REQUESTED" -> R.string.review_changes_requested to Tone.Bad
                    else -> R.string.review_commented to Tone.Plain
                }
                Act(verdict.author?.login ?: say(R.string.review_someone), toned(say(word), tone, colors), Icons.Person) { talk(verdict.url) }
            } + waiting.map { person -> Act(person.name ?: person.login, say(R.string.review_requested), Icons.Person) { talk(null) } },
            listOf(
                if (model.asksReviewers) Act(say(R.string.review_request_review), icon = Icons.RequestReview) { navigator.sheet { close -> ReviewersSheet(model.connection!!, model.ref, pull, close) { model.reread() } } }
                else Act(say(R.string.review_reviewers_on, model.forge.label), icon = Icons.Globe) { Links.browse(context, pull.url) },
            ),
        ),
    )
}

internal fun branchMenu(model: PullModel, pull: PullDetail, navigator: Navigator, context: Context, bar: FromBar): Menu {
    val updates = if (model.can("update-branch")) allowedUpdateMethods(pull) else emptyList()
    // Others who work on the branch get what is written to it.
    fun update(method: String, name: String, meaning: String) = if (method !in updates) null else Sure(say(R.string.review_update_ask, pull.headBranch), meaning, name).entry(icon = Icons.Refresh) {
        model.run("update-branch", "updateMethod" to JsonPrimitive(method), done = say(R.string.review_branch_updated))
    }
    fun copy(branch: String) = Act(say(R.string.review_copy_branch), branch, Icons.Copy) { Links.copy(context, branch); navigator.toast(say(R.string.review_branch_copied, branch)) }
    return Menu(
        MenuHead(say(R.string.review_branch), if (pull.state == "open") branchStanding(pull).text else null),
        groups = listOf(
            listOfNotNull(
                update("merge", say(R.string.review_update_merge), say(R.string.review_update_merge_detail, pull.baseBranch)),
                update("rebase", say(R.string.review_update_rebase), say(R.string.review_update_rebase_detail, pull.baseBranch)),
                if (pull.state == "open" && pull.mergeability == "conflicting" && model.asksAgent) model.taskEntry("conflicts", say(R.string.review_resolve_conflicts), icon = Icons.Ask) else null,
            ),
            listOf(pull.headBranch, pull.baseBranch).filter { it.isNotEmpty() }.map(::copy),
        ),
    )
}

internal fun stackMenu(model: PullModel, pull: PullDetail, stack: PullStack, navigator: Navigator): Menu = Menu(
    MenuHead(say(R.string.review_stack), model.stack.error),
    groups = listOf(
        // The newest layer lies on top, as in the branch.
        stack.layers.asReversed().map { layer ->
            val here = layer.number == pull.number
            Act("#${layer.number}  ${layer.title ?: layer.headBranch}", if (here) null else pullState(layer.state, layer.isDraft), Icons.PullRequest, chosen = here) {
                if (!here) navigator.open(Route.PullRequest(model.target.environmentId, model.ref.projectId, model.ref.repository, layer.number, layer.title.orEmpty(), model.ref.host))
            }
        },
        if (model.stack.error != null) listOf(Act(say(R.string.review_stack_again), icon = Icons.Refresh) { model.stack.refresh() }) else emptyList(),
    ),
)
