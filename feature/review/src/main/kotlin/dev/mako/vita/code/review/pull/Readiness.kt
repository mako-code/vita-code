package dev.mako.vita.code.review.pull

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.of
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.review.Forge
import dev.mako.vita.protocol.review.PullActivity
import dev.mako.vita.protocol.review.PullDetail
import dev.mako.vita.protocol.review.ReviewWords
import dev.mako.vita.protocol.review.Tone
import dev.mako.vita.protocol.review.failing
import dev.mako.vita.protocol.review.mergeBlock
import dev.mako.vita.protocol.review.verdicts

/** One thing between a pull request and its merge. */
internal data class Blocker(val text: String, val tone: Tone)

/** Whether a pull request can be merged, and everything that is still in the way. */
internal class Readiness(val title: String, val tone: Tone, val blockers: List<Blocker>)

/** Null once it is merged, closed or in a queue, where nothing is left to get ready. Checks the host calls optional hold up nothing. */
internal fun readiness(pull: PullDetail, activity: PullActivity?, online: Boolean, mayWrite: Boolean, stackBlock: String?, forge: Forge): Readiness? {
    if (pull.state != "open" || pull.mergeQueue != null) return null
    val words = ReviewWords.current
    val checks = pull.checks.filter { it.required != false }
    val failed = checks.count { it.failing }
    val attention = maxOf(checks.count { it.status == "action-required" }, pull.workflowApprovalsRequired ?: 0)
    val against = verdicts(activity).filter { it.state == "CHANGES_REQUESTED" }
    // What each of these says stands in a line of its own, so here only the rest is asked for.
    val refused = mergeBlock(pull.copy(isDraft = false, mergeability = "unknown", unresolvedThreadsBlockMerge = false), mayWrite, forge)
    val blockers = buildList {
        if (!online) add(Blocker(say(R.string.review_merge_offline), Tone.Plain))
        if (refused != null) add(Blocker(refused, Tone.Plain))
        if (pull.isDraft) add(Blocker(words.blockDraft(), Tone.Plain))
        if (pull.mergeability == "conflicting") add(Blocker(words.blockConflicts(pull.baseBranch), Tone.Bad))
        if (against.isNotEmpty() || pull.reviewDecision == "changes-requested") add(Blocker(against.singleOrNull()?.author?.let { words.askedForChanges(it.login) } ?: words.changesRequested(), Tone.Bad))
        if (failed > 0) add(Blocker(words.checksFailing(failed), Tone.Bad))
        if (attention > 0) add(Blocker(words.checksNeedAttention(attention), Tone.Wait))
        if (checks.any { it.status == "pending" }) add(Blocker(words.checksRunning(), Tone.Work))
        if (pull.unresolvedThreadsBlockMerge) add(Blocker(words.blockThreads(), Tone.Wait))
        if (pull.reviewDecision == "review-required") add(Blocker(words.awaitingReview(), Tone.Wait))
        if (online && stackBlock != null) add(Blocker(stackBlock, Tone.Plain))
    }.distinctBy { it.text }
    val (title, tone) = when {
        pull.isDraft -> words.stillDraft() to Tone.Plain
        pull.autoMergeEnabled == true -> words.mergesByItself() to Tone.Work
        blockers.isEmpty() -> if (pull.mergeability == "mergeable") words.readyToMerge() to Tone.Good else words.open() to Tone.Plain
        blockers.all { it.tone == Tone.Work } -> words.almostThere() to Tone.Work
        else -> words.notReady() to if (blockers.any { it.tone == Tone.Bad }) Tone.Bad else Tone.Plain
    }
    return Readiness(title, tone, blockers)
}

/** The answer first, and below it a line for everything that is in the way. */
@Composable
internal fun ReadinessSummary(ready: Readiness) = Column(Modifier.padding(top = 4.dp).semantics(mergeDescendants = true) { }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(ready.title, Vita.type.label, color = if (ready.tone == Tone.Plain) Vita.colors.ink else Vita.colors.of(ready.tone))
    for (blocker in ready.blockers) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.padding(top = 7.dp).size(6.dp).background(if (blocker.tone == Tone.Plain) Vita.colors.faint else Vita.colors.of(blocker.tone), CircleShape))
        Text(blocker.text, Vita.type.value, Modifier.weight(1f), color = Vita.colors.muted)
    }
}
