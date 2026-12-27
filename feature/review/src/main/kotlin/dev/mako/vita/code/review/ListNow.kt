package dev.mako.vita.code.review

import androidx.compose.runtime.Composable
import dev.mako.vita.protocol.review.IssueFilters
import dev.mako.vita.protocol.review.ListClaim
import dev.mako.vita.protocol.review.PlacedIssue
import dev.mako.vita.protocol.review.PlacedPull
import dev.mako.vita.protocol.review.PullListControls

/** How much a list holds: [open], of which [toReview] wait for the user's review. Both are lower bounds while there is [more]. */
data class ListNow(val open: Int, val toReview: Int = 0, val more: Boolean = false)

/** Null unless the list shows every open pull request, of all computers that can be reached. [told] says that each of them has answered, and [claim] what that is worth. */
internal fun pullsNow(rows: List<PlacedPull>, controls: PullListControls, narrowed: Boolean, told: Boolean, claim: ListClaim): ListNow? =
    if (!told || claim == ListClaim.Unsure || narrowed || controls.copy(sort = PullListControls().sort) != PullListControls()) null
    else ListNow(rows.size, rows.count { it.entry.viewerReviewRequested && it.entry.state == "open" && !it.entry.isDraft }, claim == ListClaim.AtLeast)

internal fun issuesNow(rows: List<PlacedIssue>, filters: IssueFilters, narrowed: Boolean, told: Boolean, claim: ListClaim): ListNow? =
    if (!told || claim == ListClaim.Unsure || narrowed || filters.copy(sort = IssueFilters().sort) != IssueFilters()) null else ListNow(rows.size, more = claim == ListClaim.AtLeast)

/** What the user has to review, or else how many are open. Null until the list was read, for nothing asks for it here. */
@Composable
fun pullsNow(): String? = review().pullsNow?.let {
    when {
        it.toReview > 0 -> headline(R.plurals.review_now_to_review, it.toReview, it.more)
        it.open == 0 -> say(R.string.review_now_no_pulls)
        else -> headline(R.plurals.review_pulls_open, it.open, it.more)
    }
}

@Composable
fun issuesNow(): String? = review().issuesNow?.let { if (it.open == 0) say(R.string.review_now_no_issues) else headline(R.plurals.review_issues_open, it.open, it.more) }
