package dev.mako.vita.code.review

import dev.mako.vita.protocol.review.IssueEntry
import dev.mako.vita.protocol.review.IssueFilters
import dev.mako.vita.protocol.review.IssueState
import dev.mako.vita.protocol.review.ListClaim
import dev.mako.vita.protocol.review.PlacedIssue
import dev.mako.vita.protocol.review.PlacedPull
import dev.mako.vita.protocol.review.PullEntry
import dev.mako.vita.protocol.review.PullListControls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The bar says a number only when it is true for everything. */
class ListNowTest {
    private fun pull(number: Int, asked: Boolean = false, draft: Boolean = false) = PlacedPull(
        "a", PullEntry(provider = "github", host = "github.com", projectId = "p", repository = "acme/shop", number = number, title = "", url = "", state = "open", createdAt = 1, updatedAt = 1, viewerReviewRequested = asked, isDraft = draft),
    )
    private val pulls = listOf(pull(1), pull(2, asked = true), pull(3, asked = true, draft = true))
    private val issue = PlacedIssue("a", IssueEntry("p", "", "github", "github.com", "acme/shop", "190", "#190", "It breaks", "u", state = IssueState("open", "Open"), createdAt = 1, updatedAt = 2, commentCount = 3))
    private val all = PullListControls()

    @Test
    fun `a draft does not wait for a review`() = assertEquals(ListNow(3, 1), pullsNow(pulls, all, narrowed = false, told = true, ListClaim.Exactly))

    @Test
    fun `an order changes nothing, and more to come is said`() = assertEquals(ListNow(3, 1, more = true), pullsNow(pulls, all.copy(sort = "created"), narrowed = false, told = true, ListClaim.AtLeast))

    @Test
    fun `a saved copy, a filter or a search say nothing about all of them`() {
        assertNull(pullsNow(pulls, all, narrowed = false, told = false, ListClaim.Exactly))
        assertNull(pullsNow(pulls, all, narrowed = true, told = true, ListClaim.Exactly))
        assertNull(pullsNow(pulls, all.copy(state = "merged"), narrowed = false, told = true, ListClaim.Exactly))
        assertNull(pullsNow(pulls, all.copy(involvement = "authored"), narrowed = false, told = true, ListClaim.Exactly))
        assertNull(issuesNow(listOf(issue), IssueFilters(), narrowed = false, told = false, ListClaim.Exactly))
        assertNull(issuesNow(listOf(issue), IssueFilters(state = "closed"), narrowed = false, told = true, ListClaim.Exactly))
    }

    @Test
    fun `no open issue is worth saying`() {
        assertEquals(ListNow(0), issuesNow(emptyList(), IssueFilters(), narrowed = false, told = true, ListClaim.Nothing))
        assertNull("nobody is signed in, so nobody knows", issuesNow(emptyList(), IssueFilters(), narrowed = false, told = true, ListClaim.Unsure))
        assertEquals(ListNow(1), issuesNow(listOf(issue), IssueFilters(), narrowed = false, told = true, ListClaim.Exactly))
    }
}
