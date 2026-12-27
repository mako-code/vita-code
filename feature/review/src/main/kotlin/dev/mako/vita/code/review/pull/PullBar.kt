package dev.mako.vita.code.review.pull

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.busy
import dev.mako.vita.code.review.FromBar
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.ReviewPrefs
import dev.mako.vita.code.review.act
import dev.mako.vita.code.review.review
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayCount
import dev.mako.vita.code.review.sayList
import dev.mako.vita.code.review.sure
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.pull
import dev.mako.vita.protocol.review.PullDetail
import dev.mako.vita.protocol.review.ReviewDraft
import dev.mako.vita.protocol.review.allowedMergeMethods
import dev.mako.vita.protocol.review.failing
import dev.mako.vita.protocol.review.mergeBlock
import dev.mako.vita.protocol.review.mergeMethod
import dev.mako.vita.protocol.review.mergeMethodLabel
import dev.mako.vita.protocol.review.stackMerge
import dev.mako.vita.protocol.review.verdicts
import kotlinx.coroutines.flow.merge

@Composable
internal fun rememberDrafts(model: PullModel): ReviewDraft {
    val store = review()
    return remember(model.draftKey) { store.draft(model.draftKey) }.collectAsStateWithLifecycle(ReviewDraft()).value
}

@Composable
internal fun rememberMergeMethod(model: PullModel): String? {
    val last by LocalGraph.current.prefs.state(ReviewPrefs.mergeMethod)
    return model.pull?.let { mergeMethod(it, null, model.projectMethod, last) }
}

/** The one action that brings a pull request forward, given where it stands and what this account may do. Null when that is to read it. */
private fun forward(model: PullModel, pull: PullDetail, drafts: Int, method: String?, bar: FromBar): DockAct? {
    val mine = pull.viewer != null && pull.viewer.equals(pull.author?.login, true)
    val waitsForMe = pull.viewer != null && (model.activity.value?.reviewers ?: pull.reviewers).any { it.login.equals(pull.viewer, true) }
    return when {
        drafts > 0 && model.verdicts.isNotEmpty() -> finish(model, bar)
        pull.state == "closed" -> if (model.can("reopen")) sure("reopen", pull.number, model.forge).act(say(R.string.review_reopen_short), bar) { model.run("reopen") } else null
        // What is left then, like deleting the branch, is in the menu. White never removes anything.
        pull.state == "merged" -> null
        pull.isDraft -> if (model.can("ready") && mine) sure("ready", pull.number, model.forge).act(say(R.string.review_ready), bar) { model.run("ready") } else null
        pull.mergeQueue != null || pull.autoMergeEnabled == true || waitsForMe -> null
        pull.mergeability == "conflicting" && model.asksAgent && (mine || model.writes) -> model.askAct(say(R.string.review_fix_conflicts), "conflicts", bar)
        pull.checks.any { it.failing } && mine && model.asksAgent -> model.askAct(say(R.string.review_fix_checks_short), "feedback", bar)
        method != null && mergeBlock(pull, model.writes, model.forge) == null && model.stackBlock == null && pull.reviewDecision != "review-required" && pull.reviewDecision != "changes-requested" ->
            // A saved copy decides nothing. The button stands in its place until the computer has answered.
            if (!model.current) DockAct(say(R.string.review_merge), enabled = false) { }
            else DockAct(say(R.string.review_merge), menu = { origin ->
                bar.menus.open(Menu(MenuHead(mergeTitle(model, pull)), content = { close -> MergePanel(model, method, whenReady = false, close) }), origin)
            })
        else -> null
    }
}

private fun finish(model: PullModel, bar: FromBar) = DockAct(say(R.string.review_finish)) { bar.open { close -> ReviewSheet(model, close) } }

/** The bar of a pull request. White is what brings it forward, and as long as that is reading it, Review itself. */
internal fun pullForm(model: PullModel, drafts: Int, method: String?, navigator: Navigator, bar: FromBar): DockForm {
    val pull = model.pull
    val review = DockAct(say(R.string.review_review_title)) { navigator.open(model.diff()) }
    val next = pull?.let { forward(model, it, drafts, method, bar) }
    val main = if (model.busy != null) DockAct(say(R.string.review_working), enabled = false) { } else next
    return DockForm.Actions(
        if (model.asksAgent) model.askAct(say(R.string.review_ask_agent), "ask", bar, pull != null) else null,
        if (main == null && pull != null) null else review, if (pull == null) null else main ?: review,
    )
}

/** The bar while the changes are read. The review is finished right where it is written. */
internal fun changesForm(model: PullModel, path: () -> String?, onFiles: () -> Unit, bar: FromBar): DockForm = DockForm.Actions(
    if (model.asksAgent) model.askAct(say(R.string.review_ask_agent), "ask", bar, model.pull != null, path) else null,
    DockAct(say(R.string.review_files_title), run = onFiles),
    if (model.verdicts.isEmpty()) null else finish(model, bar),
)

private fun methodName(method: String): String = when (method) {
    "squash" -> say(R.string.review_method_squash)
    "merge" -> say(R.string.review_method_merge)
    "rebase" -> say(R.string.review_method_rebase)
    "fast-forward" -> say(R.string.review_method_fast_forward)
    else -> method
}

/** The layers of a stack that a merge takes along. Null when it is only this one. */
private fun mergePlan(model: PullModel, pull: PullDetail) = model.stack.value?.let { stackMerge(it, pull.number) }?.takeIf { it.layers.size > 1 }

private fun mergeTitle(model: PullModel, pull: PullDetail): String =
    mergePlan(model, pull)?.let { sayCount(R.plurals.review_merge_layers_ask, it.layers.size) } ?: say(R.string.review_merge_ask, pull.number)

/** How the merge happens, and in one sentence what comes of it. */
@Composable
internal fun MergePanel(model: PullModel, first: String, whenReady: Boolean, close: () -> Unit) {
    val pull = model.pull ?: return
    val prefs = LocalGraph.current.prefs
    // The head that is on screen now, even if a newer one arrives while the question is open.
    val head = remember { pull.headSha }
    val methods = allowedMergeMethods(pull)
    var method by remember { mutableStateOf(first) }
    var waits by remember { mutableStateOf(whenReady) }
    val plan = mergePlan(model, pull)
    val what = if (plan != null) {
        val sentence = when (method) { "squash" -> R.string.review_merge_stack_squash; "merge" -> R.string.review_merge_stack_merge; "rebase" -> R.string.review_merge_stack_rebase; else -> R.string.review_merge_stack_fast_forward }
        say(sentence, plan.layers.joinToString(" → ") { "#${it.number}" }, model.stack.value!!.base, pull.number)
    } else {
        val sentence = when (method) { "squash" -> R.string.review_merge_one_squash; "merge" -> R.string.review_merge_one_merge; "rebase" -> R.string.review_merge_one_rebase; else -> R.string.review_merge_one_fast_forward }
        say(sentence, pull.number, pull.baseBranch)
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        if (methods.size > 1) Segments(methods.map(::methodName), methods.indexOf(method), Modifier.padding(horizontal = 8.dp)) { at ->
            method = methods[at]
            prefs[ReviewPrefs.mergeMethod] = methods[at]
        }
        // Whoever misses a way to merge reads here why it is not offered.
        val off = pull.capabilities.mergeMethods.filterNot { pull.mergeCapabilities[it] }
        if (off.isNotEmpty()) Text(say(R.string.review_methods_off, sayList(off.map(::methodName))), Vita.type.small, Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp), color = Vita.colors.muted)
        Text(if (waits) say(R.string.review_merge_ready_detail, what) else what, Vita.type.value, Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 10.dp), color = Vita.colors.muted)
        // Offered from the menu alone when it could not happen at once.
        if (!whenReady && model.can("enable-auto-merge")) ToggleRow(say(R.string.review_merge_ready), waits) { waits = it }
        val problem = model.mergeProblem(method, head, waits)
        if (problem != null) Text(problem, Vita.type.value, Modifier.padding(horizontal = 20.dp), color = Vita.colors.muted)
        Button(
            if (waits) say(R.string.review_merge_ready) else mergeMethodLabel(method),
            Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 8.dp),
            enabled = problem == null,
        ) {
            close()
            model.merge(method, head, waits)
        }
    }
}
