package dev.mako.vita.protocol.review

/** How a sentence feels: good news, a problem, waiting for the user, under way by itself, or none of these. */
enum class Tone { Plain, Good, Bad, Wait, Work }

data class Standing(val text: String, val tone: Tone, val count: String? = null)

private val words get() = ReviewWords.current

val PullCheck.failing: Boolean get() = status == "failure" || status == "cancelled"

private val checkOrder = listOf("failure", "action-required", "pending", "cancelled", "neutral", "skipped", "success")
fun sortedChecks(checks: List<PullCheck>): List<PullCheck> = checks.sortedBy { checkOrder.indexOf(it.status) }

fun checkLabel(status: String): String = when (status) {
    "success" -> words.checkPassed()
    "failure" -> words.checkFailed()
    "action-required" -> words.checkActionRequired()
    "pending" -> words.checkPending()
    "cancelled" -> words.checkCancelled()
    "skipped" -> words.checkSkipped()
    else -> words.checkNeutral()
}

fun checkTone(status: String): Tone = when (status) {
    "success" -> Tone.Good; "failure" -> Tone.Bad; "action-required" -> Tone.Wait; "pending" -> Tone.Work; else -> Tone.Plain
}

/** [blocked] workflows wait for a maintainer. A host may name them among the checks, or only count them. */
fun checksStanding(checks: List<PullCheck>, blocked: Int = 0): Standing {
    val failed = checks.count { it.failing }
    val attention = maxOf(checks.count { it.status == "action-required" }, blocked)
    val pending = checks.count { it.status == "pending" }
    val passed = checks.count { it.status == "success" }
    val of = if (checks.isEmpty()) null else words.checksPassedOf(passed, checks.size)
    return when {
        // The number stands over the word failing or blocked, so it is that of those.
        failed > 0 -> Standing(words.checksFailing(failed), Tone.Bad, words.checksPassedOf(failed, checks.size))
        attention > 0 -> Standing(words.checksNeedAttention(attention), Tone.Wait, words.checksPassedOf(attention, maxOf(checks.size, attention)))
        pending > 0 -> Standing(words.checksRunning(), Tone.Work, words.checksPending(pending))
        passed > 0 && passed == checks.size -> Standing(words.checksAllPassed(), Tone.Good, of)
        checks.isNotEmpty() -> Standing(words.checksCompleted(), if (passed > 0) Tone.Good else Tone.Plain, of)
        else -> Standing(words.checksNone(), Tone.Plain)
    }
}

/** What a review decided, in one spelling, or null for what is no review. */
val PullComment.verdict: String? get() = if (kind != "review") null else reviewState?.trim()?.uppercase()?.replace('-', '_')

enum class Approval { Current, Outdated, Former }

/** What an approval is worth now. The host knows best, and where it does not say, newer commits make it old. */
fun PullActivity.approval(comment: PullComment): Approval = when (comment.approvalConfirmed) {
    true -> Approval.Current
    false -> Approval.Former
    null -> if (comment.createdAt < newestCommit) Approval.Outdated else Approval.Current
}

/** [url] leads to what was said, where the host has an address for it. */
data class Verdict(val author: Actor?, val state: String, val outdated: Boolean = false, val url: String? = null)

/** Each reviewer's latest say. A plain comment counts only from someone who gave no verdict. */
fun verdicts(activity: PullActivity?): List<Verdict> {
    if (activity == null) return emptyList()
    val decided = LinkedHashMap<String, PullComment>()
    val commented = LinkedHashMap<String, PullComment>()
    for (comment in activity.comments) {
        val into = when (comment.verdict) { "COMMENTED" -> commented; "APPROVED", "CHANGES_REQUESTED", "DISMISSED" -> decided; else -> continue }
        val key = comment.author?.login?.lowercase() ?: comment.id
        val held = into[key]
        if (held == null || comment.createdAt >= held.createdAt) into[key] = comment
    }
    val said = LinkedHashMap<String, Verdict>()
    for ((who, comment) in decided) {
        val state = comment.verdict!!
        val approval = if (state == "APPROVED") activity.approval(comment) else Approval.Current
        if (state != "DISMISSED" && approval != Approval.Former) said[who] = Verdict(comment.author, state, approval == Approval.Outdated, comment.url)
    }
    for (person in activity.currentApprovers.orEmpty()) said[person.login.lowercase()] = Verdict(person, "APPROVED")
    for ((who, comment) in commented) if (who !in decided && who !in said) said[who] = Verdict(comment.author, "COMMENTED", url = comment.url)
    return said.values.toList()
}

fun reviewStanding(pull: PullDetail, activity: PullActivity?): Standing {
    val all = verdicts(activity)
    val against = all.count { it.state == "CHANGES_REQUESTED" }
    val approved = all.filter { it.state == "APPROVED" && !it.outdated }
    val commented = all.count { it.state == "COMMENTED" }
    val waiting = (activity?.reviewers ?: pull.reviewers).size
    return when {
        against > 0 -> Standing(words.changesRequested(), Tone.Bad, words.reviewers(against))
        approved.isNotEmpty() -> Standing(approved.singleOrNull()?.author?.let { words.approvedBy(it.login) } ?: words.reviewsApproved(), Tone.Good, words.approvedCount(approved.size))
        commented > 0 && waiting == 0 -> Standing(words.reviewed(), Tone.Plain, words.commentedCount(commented))
        waiting > 0 -> Standing(words.awaitingReview(), Tone.Plain, words.requestedCount(waiting))
        else -> Standing(words.requestReview(), Tone.Plain, words.noReviewers())
    }
}

fun branchStanding(pull: PullDetail): Standing = when {
    pull.mergeability == "conflicting" -> Standing(words.conflictsWith(pull.baseBranch), Tone.Bad)
    pull.baseComparison == "behind" -> Standing(pull.behindBy?.let { words.behindBy(it, pull.baseBranch) } ?: words.behind(pull.baseBranch), Tone.Plain)
    pull.baseComparison == "up-to-date" -> Standing(words.upToDate(), Tone.Plain)
    pull.mergeability == "mergeable" -> Standing(words.noConflicts(), Tone.Plain)
    else -> Standing(words.notReported(), Tone.Plain)
}

/** One sentence on where a pull request stands. The problem that blocks it comes first. */
fun standing(pull: PullDetail, activity: PullActivity?): Standing {
    val checks = checksStanding(pull.checks, pull.workflowApprovalsRequired ?: 0)
    val all = verdicts(activity)
    val against = all.filter { it.state == "CHANGES_REQUESTED" }
    val approvals = all.count { it.state == "APPROVED" && !it.outdated }
    val approved = if (approvals > 0) words.partApprovals(approvals) else if (pull.reviewDecision == "approved") words.partApproved() else null
    val failed = pull.checks.count { it.failing }
    val checksPart = when {
        failed > 0 -> words.partChecksFailing(failed)
        checks.tone == Tone.Wait -> words.partChecksAttention()
        checks.tone == Tone.Work -> words.partChecksRunning()
        checks.tone == Tone.Good -> words.partChecksPassed()
        else -> null
    }
    fun say(lead: String, tone: Tone, vararg rest: String?): Standing {
        val facts = rest.filterNotNull()
        return Standing(when (facts.size) { 0 -> lead; 1 -> words.two(lead, facts[0]); else -> words.three(lead, facts[0], facts[1]) }, tone)
    }
    val reviewWanted = pull.reviewDecision == "review-required" || (approvals == 0 && pull.reviewDecision != "approved" && (activity?.reviewers ?: pull.reviewers).isNotEmpty())
    val waitsForViewer = pull.viewer != null && (activity?.reviewers ?: pull.reviewers).any { it.login.equals(pull.viewer, true) }
    return when {
        pull.state == "merged" -> Standing(words.mergedInto(pull.baseBranch), Tone.Good)
        pull.state == "closed" -> Standing(words.closedWithoutMerging(), Tone.Plain)
        pull.isDraft -> say(words.stillDraft(), Tone.Plain, checksPart)
        pull.mergeQueue != null -> Standing(words.inMergeQueue(pull.mergeQueue.position), Tone.Work)
        pull.mergeability == "conflicting" -> say(words.conflictsWith(pull.baseBranch), Tone.Bad, checksPart, approved)
        against.isNotEmpty() || pull.reviewDecision == "changes-requested" ->
            say(against.singleOrNull()?.author?.let { words.askedForChanges(it.login) } ?: words.changesRequested(), Tone.Bad, checksPart)
        failed > 0 -> say(words.notReady(), Tone.Bad, checksPart, approved)
        pull.autoMergeEnabled == true -> say(words.mergesByItself(), Tone.Work, checksPart, approved)
        pull.unresolvedThreadsBlockMerge -> Standing(words.blockThreads(), Tone.Wait)
        reviewWanted -> say(words.awaitingReview(), if (waitsForViewer) Tone.Wait else Tone.Plain, checksPart, approved)
        checks.tone == Tone.Wait || checks.tone == Tone.Work -> say(words.almostThere(), checks.tone, checksPart, approved)
        pull.mergeability == "mergeable" -> say(words.readyToMerge(), Tone.Good, approved, checksPart)
        else -> say(words.open(), Tone.Plain, approved, checksPart)
    }
}

// What may be done

fun allowedMergeMethods(pull: PullDetail): List<String> = pull.capabilities.mergeMethods.filter { pull.mergeCapabilities[it] }
fun allowedUpdateMethods(pull: PullDetail): List<String> = pull.capabilities.updateMethods.orEmpty().filter { it in pull.viewerPermissions.updateMethods.orEmpty() }

/** The host supports it, the account may, and the pull request is in a state for it. */
fun canRun(pull: PullDetail, action: String): Boolean {
    if (action !in pull.capabilities.actions || action !in pull.viewerPermissions.actions) return false
    when (action) {
        "reopen" -> return pull.state == "closed"
        "revert" -> return pull.state == "merged"
        "delete-branch" -> return pull.state != "open" && pull.capabilities.deleteBranch == true
    }
    if (pull.state != "open") return false
    return when (action) {
        "update-branch" -> pull.baseComparison == "behind" && pull.mergeability == "mergeable" && allowedUpdateMethods(pull).isNotEmpty()
        "approve-workflows" -> (pull.workflowApprovalsRequired ?: 0) > 0
        "ready" -> pull.isDraft
        "draft" -> !pull.isDraft
        "merge" -> !pull.isDraft && !pull.unresolvedThreadsBlockMerge && pull.mergeability != "conflicting" && allowedMergeMethods(pull).isNotEmpty()
        "enable-auto-merge" -> !pull.isDraft && pull.autoMergeEnabled == false && pull.mergeability != "conflicting" && allowedMergeMethods(pull).isNotEmpty()
        "disable-auto-merge" -> pull.autoMergeEnabled == true
        "close" -> true
        else -> false
    }
}

fun actionLabel(action: String, forge: Forge): String = when (action) {
    "merge" -> forge.pick(words.mergePull(), words.mergeMerge(), words.mergeChange())
    "ready" -> words.markReady()
    "draft" -> words.convertToDraft()
    "close" -> forge.pick(words.closePull(), words.closeMerge(), words.closeChange())
    "reopen" -> forge.pick(words.reopenPull(), words.reopenMerge(), words.reopenChange())
    "update-branch" -> words.updateBranch()
    "enable-auto-merge" -> words.mergeWhenReady()
    "disable-auto-merge" -> words.cancelAutoMerge()
    "revert" -> words.createRevert()
    "delete-branch" -> words.deleteBranch()
    "approve-workflows" -> words.approveWorkflows()
    else -> action
}

fun mergeMethodLabel(method: String): String = when (method) {
    "squash" -> words.squash()
    "merge" -> words.mergeCommit()
    "rebase" -> words.rebase()
    "fast-forward" -> words.fastForward()
    else -> method
}

fun mergeMethodDetail(method: String): String = when (method) {
    "squash" -> words.squashDetail()
    "merge" -> words.mergeCommitDetail()
    "rebase" -> words.rebaseDetail()
    else -> words.fastForwardDetail()
}

/** The first allowed of: picked now, the project's default, the one used last here, squash. */
fun mergeMethod(pull: PullDetail, picked: String?, project: String?, last: String?): String? {
    val allowed = allowedMergeMethods(pull)
    return listOf(picked, project, last, "squash").firstOrNull { it != null && it in allowed } ?: allowed.firstOrNull()
}

/** Why merging is not possible, or null when it is. */
fun mergeBlock(pull: PullDetail, mayWrite: Boolean, forge: Forge): String? = when {
    pull.state == "merged" -> words.blockMerged()
    pull.state == "closed" -> words.blockClosed()
    !mayWrite -> words.blockReadOnly()
    "merge" !in pull.capabilities.actions -> words.blockHost(forge.label)
    "merge" !in pull.viewerPermissions.actions -> words.blockAccount()
    pull.isDraft -> words.blockDraft()
    pull.mergeability == "conflicting" -> words.blockConflicts(pull.baseBranch)
    pull.unresolvedThreadsBlockMerge -> words.blockThreads()
    allowedMergeMethods(pull).isEmpty() -> words.blockMethods()
    else -> null
}

private fun same(one: String?, other: String?) = one != null && other != null && one.trim().equals(other.trim(), true)

fun mayEdit(pull: PullDetail): Boolean = pull.capabilities.edit?.changeRequest == true &&
    (pull.viewerPermissions.editChangeRequest ?: (same(pull.viewer, pull.author?.login) || "merge" in pull.viewerPermissions.actions))

fun mayEditComment(pull: PullDetail, kind: String, author: Actor?, canEdit: Boolean?): Boolean =
    pull.capabilities.edit?.comment == true && kind != "review" && (canEdit ?: same(pull.viewer, author?.login))

fun mayAllowMaintainers(pull: PullDetail): Boolean = pull.state == "open" && pull.capabilities.edit?.maintainerEdits == true &&
    pull.viewerPermissions.maintainerEdits == true && pull.maintainerCanModify != null

fun mayComment(pull: PullDetail): Boolean = pull.capabilities.comment && pull.viewerPermissions.comment
fun mayReply(pull: PullDetail): Boolean = pull.capabilities.review.reply && pull.viewerPermissions.comment
fun mayResolve(pull: PullDetail, thread: Discussion): Boolean = pull.capabilities.review.resolve && pull.viewerPermissions.resolve && thread.canResolve != false
fun allowedVerdicts(pull: PullDetail): List<String> = if (pull.state != "open") emptyList() else pull.capabilities.review.verdicts.filter { it in pull.viewerPermissions.verdicts }
fun mayCommentOnLines(pull: PullDetail): Boolean = pull.state == "open" && pull.capabilities.review.inlineComment && pull.viewerPermissions.comment && allowedVerdicts(pull).isNotEmpty()
fun mayReact(pull: PullDetail, kind: String): Boolean = pull.capabilities.reactions == true && !(kind == "review" && (pull.provider == "gitcafe" || pull.provider == "gitlab"))

/** Checks read by themselves replace those of the detail when they are newer. */
fun PullDetail.withChecks(live: PullChecks?): PullDetail {
    if (live == null) return this
    if (observedAt != null && live.observedAt != null && live.observedAt < observedAt) return this
    val approvals = live.workflowApprovalsRequired ?: if (workflowApprovalsRequired != null && live.checks.none { it.status == "action-required" }) 0 else workflowApprovalsRequired
    return copy(state = if (state == "merged") state else live.state, checks = live.checks, workflowApprovalsRequired = approvals)
}

fun checksInterval(checks: List<PullCheck>): Long =
    if (checks.isEmpty() || checks.any { it.status == "pending" || it.status == "action-required" }) 45_000 else 60_000

// Stacks

class StackMerge(val position: Int, val layers: List<StackLayer>, val heads: List<Pair<Int, String>>, val block: String?)

/** The layers a merge through [number] lands, lowest first, and what is in the way. */
fun stackMerge(stack: PullStack, number: Int): StackMerge {
    val at = stack.layers.indexOfFirst { it.number == number }
    val layers = stack.layers.take(at + 1).filter { it.state != "merged" }
    val heads = layers.mapNotNull { layer -> layer.headSha?.let { layer.number to it } }
    val block = when {
        at < 0 -> words.stackGone(number)
        stack.layers[at].state != "open" || layers.isEmpty() -> words.stackDone()
        layers.any { it.state != "open" } -> words.stackClosed()
        layers.any { it.isDraft == true } -> words.stackDraft()
        heads.size != layers.size -> words.stackStale()
        else -> null
    }
    return StackMerge(at + 1, layers, heads, block)
}

// Activity

data class ActivityFilter(val kind: String = "all", val bots: Boolean = false, val resolved: Boolean = false, val newestFirst: Boolean = true)

sealed interface ActivityEntry {
    val at: Long
    val key: String

    data class Comment(val comment: PullComment) : ActivityEntry {
        override val at get() = comment.createdAt
        override val key get() = "comment:${comment.id}"
    }
    data class Thread(val thread: Discussion) : ActivityEntry {
        override val at get() = thread.comments.firstOrNull()?.createdAt ?: 0
        override val key get() = "thread:${thread.id}"
    }
    data class Commit(val commit: PullCommit) : ActivityEntry {
        override val at get() = commit.committedDate
        override val key get() = "commit:${commit.oid}"
    }
}

class Timeline(val entries: List<ActivityEntry>, val hidden: Int, val truncated: Boolean)

/** GitLab keeps an approval that was taken back in the history, so the taking back stays in sight with it. */
fun withdrawn(comment: PullComment, provider: String?): Boolean = provider == "gitlab" && comment.verdict == "DISMISSED"

fun timeline(activity: PullActivity, filter: ActivityFilter, provider: String? = null): Timeline {
    val inThreads = activity.discussions.flatMapTo(HashSet()) { thread -> thread.comments.map { it.id } }
    val comments = activity.comments.filter { it.id !in inThreads }
    val shownComments = if (filter.kind == "commits") emptyList() else comments.filter { comment ->
        val state = comment.verdict
        // A bot's approval or change request is a verdict, not chatter.
        withdrawn(comment, provider) || (filter.bots || comment.author?.isBot != true || state == "APPROVED" || state == "CHANGES_REQUESTED") && (filter.resolved || state != "DISMISSED")
    }
    val shownThreads = if (filter.kind == "commits") emptyList() else activity.discussions.filter { thread ->
        (filter.resolved || !thread.isResolved) &&
            (filter.bots || thread.count > thread.comments.size || thread.nextCommentsCursor != null || thread.comments.any { it.author?.isBot != true })
    }
    val commits = if (filter.kind == "comments") emptyList() else activity.commits
    // A review that says nothing is already told by its line comments or the reviewers row.
    val entries = shownComments.map(ActivityEntry::Comment) + shownThreads.map(ActivityEntry::Thread) + commits.map(ActivityEntry::Commit)
    val hidden = comments.size - shownComments.size + activity.discussions.size - shownThreads.size + activity.commits.size - commits.size
    return Timeline(
        if (filter.newestFirst) entries.sortedByDescending { it.at } else entries.sortedBy { it.at },
        hidden, filter.kind != "commits" && (activity.commentsTruncated || activity.reviewThreadsTruncated == true),
    )
}

// Reactions

val reactionOrder = listOf("thumbs-up", "thumbs-down", "laugh", "hooray", "confused", "heart", "rocket", "eyes")

fun reactionEmoji(content: String): String = when (content) {
    "thumbs-up" -> "👍"; "thumbs-down" -> "👎"; "laugh" -> "😄"; "hooray" -> "🎉"; "confused" -> "😕"; "heart" -> "❤️"; "rocket" -> "🚀"; "eyes" -> "👀"; else -> content
}

/** A reaction that was touched: whether it is wanted now, and whether the host has taken that. */
class Tap(val on: Boolean, val saved: Boolean = false)

/**
 * The taps that still have to be laid over what the host says. One it has taken goes as soon as it says the same, also
 * when a quick second tap undid the first and nothing it says ever changed. Kept longer, it would hide what others do.
 */
fun Map<String, Tap>.unsettled(reactions: List<Reaction>): Map<String, Tap> =
    filter { (content, tap) -> !tap.saved || reactions.any { it.content == content && it.viewerHasReacted } != tap.on }

/** Lays the taps a server has not confirmed yet over what it last said. */
fun List<Reaction>.withTaps(taps: Map<String, Tap>): List<Reaction> {
    if (taps.isEmpty()) return this
    val by = associateByTo(HashMap()) { it.content }
    for ((content, tap) in taps) {
        val on = tap.on
        val held = by[content]
        if (held == null) {
            if (on) by[content] = Reaction(content, 1, viewerHasReacted = true)
        } else if (held.viewerHasReacted != on) {
            val count = held.count + if (on) 1 else -1
            if (count <= 0) by.remove(content) else by[content] = held.copy(count = count, viewerHasReacted = on)
        }
    }
    return reactionOrder.mapNotNull { by[it] }
}

// Work for an agent

fun agentPrompt(task: String, forge: Forge): String {
    val noun = forge.noun
    val short = forge.short
    return when (task) {
        "explain" -> "Explain this $noun. Read the diff and walk through its purpose, the changes, the risks, and what I should read closely before approving. Do not change any code."
        "feedback" -> "Address the actionable feedback and failing checks on this $noun. Fetch the latest review threads and check results, skip resolved feedback, and verify each finding before changing code. First confirm this thread is on the $short's branch; if it isn't, prepare the $short in its own worktree. Keep the fixes focused and run the relevant checks."
        "conflicts" -> "Resolve this $noun's conflicts with its base branch. First confirm this thread is on the $short's branch; if it isn't, prepare the $short in its own worktree. Bring it up to date using this repository's convention, preserve the intent of both sides, and run the relevant checks before pushing."
        "watch" -> "Watch this $noun for check results, new feedback, and conflicts using T3's pull request watch. End the turn once the watch is armed. When it wakes you, assess what changed and report what needs attention."
        else -> ""
    }
}

// Completions

data class Completion(val sigil: Char, val query: String, val start: Int, val end: Int)

private val completionToken = Regex("""^(?:(\(*)@([\p{L}\p{N}_][\p{L}\p{M}\p{N}_.-]*)?|([#!])([\p{L}\p{N}_-][\p{L}\p{M}\p{N}_-]*)?)$""")

/** The `@name`, `#12` or `!12` being typed at the caret. */
fun completionAt(text: String, caret: Int, mentions: Boolean, sigils: List<String>): Completion? {
    val end = caret.coerceIn(0, text.length)
    val next = text.getOrNull(end)
    if (next != null && !next.isWhitespace() && next != ')') return null
    var start = end
    while (start > 0 && !text[start - 1].isWhitespace()) start--
    val match = completionToken.matchEntire(text.substring(start, end)) ?: return null
    val sigil = match.groupValues[3]
    if (sigil.isNotEmpty()) return if (next != ')' && sigil in sigils) Completion(sigil[0], match.groupValues[4], start, end) else null
    return if (mentions) Completion('@', match.groupValues[2], start + match.groupValues[1].length, end) else null
}

private val badgeHosts = (
    "static.devin.ai/assets/ cursor.com/assets/images/ storage.googleapis.com/coderabbit_public_assets/ greptile-static-assets.s3.amazonaws.com/badges/ static.graphite.dev/ " +
        "qodo.ai/wp-content/uploads/ cubic.dev/buttons/ github.githubassets.com/static/images/icons/copilot-code-review/ gstatic.com/codereviewagent/ vercel.com/vercel-agent-view-suggestion- " +
        "agents-vade-review.vercel.sh/ new-codeant-butcket.s3.us-west-1.amazonaws.com/badges/ pr-comments-assets.blacksmith.sh/ app.roocode.com/cloud-agents/github/ app.parameter.ai/_static/icons/ " +
        "img.shields.io/ raster.shields.io/ dependabot-badges.githubapp.com/ developer.mend.io/api/mc/badges/ api.securityscorecards.dev/projects/ github-app-statics.socket.dev/ " +
        "static.deepsource.com/comment_artifacts/ sonarsource.github.io/sonarcloud-github-static-resources/ codescene.io/imgs/svg/ app.codecov.io/gh/ github.com/codecov/engineering-team/assets/ " +
        "codspeed.io/pr-report/ static.trunk.io/assets/ res.cloudinary.com/snyk/ api.segment.io/v1/pixel/ cla-assistant.io/pull/badge/ vercel.com/static/status/ vercel.com/api/www/avatar " +
        "app.netlify.com/qr-code/ workers.cloudflare.com/logo.svg user-images.githubusercontent.com/23264/106598434-9e719e00-654f-11eb-9e59-6167043cfa01.png qr.expo.dev/"
    ).split(' ')

/** Badges that review bots paste into every text say nothing about the change. */
fun isBotBadge(url: String): Boolean {
    val path = url.replace(Regex("^https?://(?:www\\.)?", RegexOption.IGNORE_CASE), "").lowercase()
    return badgeHosts.any(path::startsWith)
}
