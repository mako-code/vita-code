package dev.mako.vita.code.review.pull

import android.app.Activity
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.review.Glyphs
import dev.mako.vita.code.review.LabelDots
import dev.mako.vita.code.review.Links
import dev.mako.vita.code.review.MenuRow
import dev.mako.vita.code.review.PendingActs
import dev.mako.vita.code.review.QuietAction
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.Refreshing
import dev.mako.vita.code.review.ThingPage
import dev.mako.vita.code.review.Trouble
import dev.mako.vita.code.review.changedLines
import dev.mako.vita.code.review.grouped
import dev.mako.vita.code.review.lasting
import dev.mako.vita.code.review.of
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.reason
import dev.mako.vita.code.review.rememberFromBar
import dev.mako.vita.code.review.rememberSpot
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayCount
import dev.mako.vita.code.review.sayList
import dev.mako.vita.code.review.spot
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.LocalBesideList
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.PullPart
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Skeleton
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.agoInWords
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.kit.Fact
import dev.mako.vita.code.ui.kit.Facts
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.answer
import dev.mako.vita.protocol.line
import dev.mako.vita.protocol.pull
import dev.mako.vita.protocol.review.Artifacts
import dev.mako.vita.protocol.review.PullAnchor
import dev.mako.vita.protocol.review.PullDetail
import dev.mako.vita.protocol.review.Timeline
import dev.mako.vita.protocol.review.Tone
import dev.mako.vita.protocol.review.branchStanding
import dev.mako.vita.protocol.review.checksStanding
import dev.mako.vita.protocol.review.digestNames
import dev.mako.vita.protocol.review.linkedCommit
import dev.mako.vita.protocol.review.parsePullAnchor
import dev.mako.vita.protocol.review.standing
import dev.mako.vita.protocol.review.verdicts
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** A pull request: what it is about, how it stands, the author's words and the files. What can be done with it is in the bar. */
@Composable
fun PullRequestScreen(route: Route.PullRequest) {
    val target = if (route.fromContext) PullTarget(route.environmentId, dev.mako.vita.protocol.review.PullRef(route.projectId, route.host, route.repository, route.number))
        else rememberPullTarget(route.environmentId, route.projectId, route.host, route.repository, route.number)
    val model = rememberPull(target)
    val back = if (LocalBesideList.current(route)) null else LocalNavigator.current::back
    val title = model.pull?.title ?: model.entry?.title ?: route.title.ifEmpty { "${route.repository.substringAfterLast('/')} #${route.number}" }
    if (route.part == null) PullPage(route, model, title, back) else PartPage(route, model, title, back)
}

@Composable
internal fun PullPage(route: Route.PullRequest, model: PullModel, title: String, onBack: (() -> Unit)?) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val pull = model.pull
    val anchor = remember(route.url) { parsePullAnchor(route.url) }
    val files = rememberPullFiles(model, null)
    val guide = rememberGuide(model, visible = false)
    val bar = rememberFromBar()
    val drafts = rememberDrafts(model)
    val method = rememberMergeMethod(model)
    FollowLink(route, anchor, files, pull)
    PageDock(pullForm(model, drafts.comments.size, method, navigator, bar))
    PullRefreshing(model, { files.reload(); guide.refresh() }) {
        ThingPage(title, onBack, menu = { pullMenu(model, navigator, context, bar, method) }) {
            item(key = "standing", contentType = "standing") { Standing(model) }
            if (model.pending.isNotEmpty()) item(key = "pending", contentType = "pending") { PendingActs(model.pending) }
            if (pull == null) {
                if (model.detail.error != null) item(key = "error") { PullFailed(model) } else item(key = "loading") { PullLoading() }
                return@ThingPage
            }
            item(key = "facts", contentType = "facts") {
                PullFacts(model, pull, checksFirst = anchor == PullAnchor.Checks)
                AppNotice(model)
                if (model.detail.error != null && model.online) Trouble(model.detail.error!!) { model.detail.refresh() }
            }
            item(key = "description", contentType = "description") { Description(model, pull) }
            item(key = "rows", contentType = "rows") {
                PullRows(route, model, pull, guide)
                WorkflowRuns(pull = model.ref.copy(host = model.host), url = pull.url)
            }
            pullFiles(model, files)
        }
    }
}

/** What happened to a pull request, its guide or its artifacts, on a page of their own. */
@Composable
internal fun PartPage(route: Route.PullRequest, model: PullModel, title: String, onBack: (() -> Unit)?) {
    val part = route.part ?: return
    val list = rememberLazyListState()
    val anchor = remember(route.url) { parsePullAnchor(route.url) }
    val navigator = LocalNavigator.current
    val guide = rememberGuide(model, visible = part == PullPart.Guide)
    val artifacts = rememberArtifacts(model, enabled = part == PullPart.Artifacts)
    val talk = rememberTalk(model, anchor, route)
    val place = remember(list) { TalkPlace(list) }
    val bar = rememberFromBar()
    val name = say(when (part) { PullPart.Activity -> R.string.review_activity; PullPart.Guide -> R.string.review_guide; PullPart.Artifacts -> R.string.review_artifacts })
    val ask = if (model.asksAgent) model.askAct(say(R.string.review_ask_agent), "ask", bar, model.pull != null) else null
    PageDock(
        when (part) {
            // Here the talk goes on, so that is what the bar takes words for.
            PullPart.Activity -> DockForm.Actions(
                if (model.comments) DockAct(say(R.string.review_write_comment)) { bar.open { close -> CommentSheet(model, close) } } else ask,
                DockAct(say(R.string.review_review_title)) { navigator.open(model.diff()) }, null,
            )
            PullPart.Guide -> DockForm.Actions(ask, null, guideAct(model, guide, navigator))
            PullPart.Artifacts -> DockForm.Actions(ask, null, null)
        },
    )
    PullRefreshing(model, { guide.refresh(); artifacts.answer.refresh() }) {
        ThingPage(name, onBack, list) {
            item(key = "about", contentType = "about") { Text(title, Vita.type.small, Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp), color = Vita.colors.muted, maxLines = 2) }
            if (model.pull == null) {
                if (model.detail.error != null) item(key = "error") { PullFailed(model) } else item(key = "loading") { PullLoading() }
                return@ThingPage
            }
            when (part) {
                PullPart.Activity -> activity(model, talk, place)
                PullPart.Guide -> guide(model, guide)
                PullPart.Artifacts -> artifacts(model, artifacts)
            }
        }
    }
    // Until the pull request is there, the list has none of the entries.
    if (part == PullPart.Activity && model.pull != null) {
        Follow(model, route, talk, list, place)
        KeepTalkPlace(place, talk)
    }
}

@Composable
private fun PullRefreshing(model: PullModel, also: () -> Unit, content: @Composable () -> Unit) {
    var pulled by remember { mutableStateOf(false) }
    LaunchedEffect(pulled) { if (pulled) { delay(300); snapshotFlow { model.detail.loading }.first { !it }; pulled = false } }
    Refreshing(pulled, { pulled = model.online; model.refresh(also) }, content = content)
}

private val PullDetail.hasArtifacts: Boolean get() = capabilities.artifacts == true && headSha != null

/**
 * A link to code goes on to the changes, and one to something that was said to the activity. Hosts name a
 * file by a digest of its path, so the files are needed first.
 */
@Composable
private fun FollowLink(route: Route.PullRequest, anchor: PullAnchor?, files: PullFiles, pull: PullDetail?) {
    val navigator = LocalNavigator.current
    val talk = anchor is PullAnchor.Timeline || anchor == PullAnchor.Commits
    val artifacts = anchor == PullAnchor.Artifacts
    var done by rememberSaveable(route.url) { mutableStateOf(!talk && !artifacts && anchor !is PullAnchor.Diff && anchor != PullAnchor.Code) }
    val hasArtifacts = if (artifacts) pull?.hasArtifacts else null
    LaunchedEffect(route.url, files.all, files.loading, files.more, files.error, hasArtifacts, done) {
        if (done) return@LaunchedEffect
        if (artifacts) {
            if (hasArtifacts == null) return@LaunchedEffect
            done = true
            if (hasArtifacts) navigator.open(route.copy(part = PullPart.Artifacts))
            return@LaunchedEffect
        }
        if (talk) {
            done = true
            navigator.open(route.copy(part = PullPart.Activity))
            return@LaunchedEffect
        }
        val commit = linkedCommit(route.url)
        val named = (anchor as? PullAnchor.Diff)?.takeIf { commit == null }
        val file = named?.let { files.all.find { file -> digestNames(it.digest, file.path) } }
        if (named != null && file == null && files.error == null && (!files.loaded || files.loading || files.more)) {
            if (files.more && !files.loading) files.loadMore()
            return@LaunchedEffect
        }
        done = true
        navigator.open(Route.PullRequestDiff(route.environmentId, route.projectId, route.repository, route.number, file?.path, route.host, commit, named?.line, named?.oldSide == true))
    }
}

/** Who opened it and when, and below that whether it can be merged and all that is in its way. */
@Composable
private fun Standing(model: PullModel) {
    val pull = model.pull
    val entry = model.entry
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val author = pull?.author ?: entry?.author
        val opened = (pull?.createdAt ?: entry?.createdAt)?.let { agoInWords(it) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                listOfNotNull(
                    "${model.ref.repository.substringAfterLast('/')} #${model.ref.number}",
                    if (opened == null) author?.login else if (author == null) say(R.string.review_opened_ago, opened) else say(R.string.review_opened_by, author.login, opened),
                    if (model.online) null else say(R.string.review_offline),
                ).joinToString("  ·  "),
                Vita.type.value, Modifier.weight(1f, fill = false), color = Vita.colors.muted,
            )
            if ((pull?.visibility ?: entry?.visibility) == "private") Icon(Glyphs.Lock, Modifier.semantics { contentDescription = say(R.string.review_private) }, 14.dp, Vita.colors.faint)
        }
        if (pull == null) return@Column
        val ready = readiness(pull, model.activity.value, model.online, !model.online || model.writes, model.stackBlock, model.forge)
        if (ready == null) {
            // It is over or on its way, and one line says so.
            val stand = remember(pull) { standing(pull.copy(checks = emptyList(), reviewDecision = null), null) }
            Text(stand.text, Vita.type.value, color = if (stand.tone == Tone.Plain) Vita.colors.ink else Vita.colors.of(stand.tone))
            return@Column
        }
        ReadinessSummary(ready)
        if (model.online && model.stackBlock != null && model.stack.error != null && model.stackActions) QuietAction(say(R.string.review_stack_again), Modifier.graphicsLayer { translationX = -12.dp.toPx() }) { model.stack.refresh() }
    }
}

@Composable
private fun PullLoading() {
    if (!lasting(true)) return
    Column(Modifier.padding(horizontal = 24.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Skeleton(Modifier.fillMaxWidth().height(42.dp))
        repeat(3) { Skeleton(Modifier.fillMaxWidth(0.9f - it * 0.14f).height(18.dp)) }
        Skeleton(Modifier.fillMaxWidth().height(140.dp))
    }
}

@Composable
private fun PullFailed(model: PullModel) {
    val navigator = LocalNavigator.current
    val signIn = model.detail.failure.reason?.startsWith("cli-") == true
    Column(Modifier.padding(top = 24.dp)) {
        Text(model.forge.say(R.string.review_pull_failed_pull, R.string.review_pull_failed_merge, R.string.review_pull_failed_change), Vita.type.body, Modifier.padding(horizontal = 24.dp))
        Text(model.detail.error.orEmpty(), Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Vita.colors.muted)
        Row(Modifier.padding(horizontal = 12.dp)) {
            QuietAction(say(R.string.review_try_again)) { model.detail.refresh() }
            if (signIn) QuietAction(say(R.string.review_open_settings)) { navigator.open(Route.Settings("code-hosts", model.target.environmentId)) }
        }
    }
}

/** Changes, checks, reviews. Each answers in a word and opens what is behind it. */
@Composable
private fun PullFacts(model: PullModel, pull: PullDetail, checksFirst: Boolean) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val menus = LocalMenus.current
    val colors = Vita.colors
    val origin = rememberOrigin(22.dp, 12.dp)
    val checks = remember(pull) { checksStanding(pull.checks, pull.workflowApprovalsRequired ?: 0) }
    val said = remember(model.activity.value) { verdicts(model.activity.value) }
    val asked = (model.activity.value?.reviewers ?: pull.reviewers).size
    // The count and what it counts, the most pressing first. The menu tells who said what.
    val (count, what) = listOf(
        said.count { it.state == "CHANGES_REQUESTED" } to (R.string.review_changes_requested to Tone.Bad), said.count { it.state == "APPROVED" && !it.outdated } to (R.string.review_approved to Tone.Good),
        asked to (R.string.review_requested to Tone.Plain), said.size to (R.string.review_commented to Tone.Plain),
    ).firstOrNull { it.first > 0 } ?: (0 to (R.string.review_reviews to Tone.Plain))
    fun toned(text: String, tone: Tone) = buildAnnotatedString { withStyle(SpanStyle(if (tone == Tone.Plain) colors.ink else colors.of(tone))) { append(text) } }
    val hasChecks = pull.checks.isNotEmpty() || (pull.workflowApprovalsRequired ?: 0) > 0
    val checksOrigin = rememberOrigin(22.dp, 12.dp)
    fun checkOptions() = checksMenu(model, pull, colors, navigator, context, menus)
    val openChecks = { menus.open(checkOptions(), checksOrigin) }
    menus.Follow(checksOrigin, pull.headSha to pull.workflowApprovalsRequired) { checkOptions() }
    var first by rememberSaveable { mutableStateOf(checksFirst) }
    LaunchedEffect(first) { if (first && hasChecks) { first = false; openChecks() } }
    Facts(
        listOf(
            Fact(changedLines(pull.additions, pull.deletions, colors), sayCount(R.plurals.review_files, pull.changedFiles)) { navigator.open(model.diff()) },
            Fact(
                if (hasChecks) toned(checks.count ?: checks.text, if (checks.tone == Tone.Good) Tone.Plain else checks.tone) else AnnotatedString(say(R.string.review_none_yet)),
                say(when (checks.tone) { Tone.Good -> R.string.review_checks_passed; Tone.Bad -> R.string.review_checks_failing; Tone.Work -> R.string.review_checks_running; Tone.Wait -> R.string.review_checks_blocked; else -> R.string.review_checks }),
                if (hasChecks) openChecks else null,
            ),
            Fact(
                if (count == 0) AnnotatedString(say(R.string.review_none_yet)) else toned(grouped(count), what.second), say(what.first),
                if (count == 0 && !model.asksReviewers) null else ({ menus.open(reviewsMenu(model, pull, colors, navigator, context), origin) }),
            ),
        ),
        Modifier.menuOrigin(origin).menuOrigin(checksOrigin).padding(horizontal = 24.dp, vertical = 16.dp),
    )
}

@Composable
private fun AppNotice(model: PullModel) {
    val missing = rememberAppMissing(model)
    if (!missing) return
    val context = LocalContext.current
    val owner = model.ref.repository.substringBefore('/')
    Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text(say(R.string.review_app_missing, owner), Vita.type.small, color = Vita.colors.muted)
        QuietAction(say(R.string.review_app_install, owner), Modifier.graphicsLayer { translationX = -12.dp.toPx() }) { Links.browse(context, "https://github.com/apps/t3-code-for-github/installations/new") }
    }
}

/** What else is known about it, a line each: the value answers, and a touch leads on. */
@Composable
private fun PullRows(route: Route.PullRequest, model: PullModel, pull: PullDetail, guide: GuideModel) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val bar = rememberFromBar()
    val stack = model.stack.value ?: rememberSavedStack(model)
    val at = stack?.layers?.indexOfFirst { it.number == pull.number } ?: -1
    Rows(Modifier.padding(top = 12.dp)) {
        if (pull.headBranch.isNotEmpty() || pull.state == "open") MenuRow(say(R.string.review_branch), if (pull.state == "open") branchStanding(pull).text else pull.headBranch) { branchMenu(model, pull, navigator, context, bar) }
        if (stack != null && at >= 0 && stack.layers.size > 1) MenuRow(say(R.string.review_stack), say(R.string.review_position, grouped(at + 1), grouped(stack.layers.size))) { stackMenu(model, pull, stack, navigator) }
        if (pull.labels.isNotEmpty() || model.labels) ValueRow(
            say(R.string.review_labels), if (pull.labels.isEmpty()) say(R.string.review_none_yet) else sayList(pull.labels.map { it.name }),
            trailing = if (pull.labels.isEmpty()) null else ({ LabelDots(pull.labels) }),
            onClick = if (model.labels) ({ navigator.sheet { close -> LabelsSheet(model, close) } }) else null,
        )
        val talk = model.activity.value
        val comments = if (talk == null) null else talk.comments.count { it.body.isNotBlank() } + talk.discussions.sumOf { it.count }
        PartRow(route, PullPart.Activity, say(R.string.review_activity), comments?.let { if (it > 0) sayCount(R.plurals.review_comments, it) else say(R.string.review_none_yet) })
        if (guide.enabled) PartRow(route, PullPart.Guide, say(R.string.review_guide), if (guide.running) say(R.string.review_guide_writing) else guide.guide?.let { agoInWords(it.generatedAt) } ?: say(R.string.review_none_yet))
        if (pull.hasArtifacts) PartRow(route, PullPart.Artifacts, say(R.string.review_artifacts), null)
    }
}

/** A row that grows into a page about one part of the pull request. */
@Composable
private fun PartRow(route: Route.PullRequest, part: PullPart, name: String, value: String?) {
    val navigator = LocalNavigator.current
    val spot = rememberSpot()
    ValueRow(name, value, Modifier.spot(spot)) { navigator.open(route.copy(url = null, part = part), spot.bounds) }
}
