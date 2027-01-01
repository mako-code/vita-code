package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.PastedSecret
import dev.mako.vita.protocol.composerTokens
import dev.mako.vita.protocol.review.PullCheck
import dev.mako.vita.protocol.review.PullComment
import dev.mako.vita.protocol.review.PullDetail
import dev.mako.vita.protocol.review.pullCheckRecord
import dev.mako.vita.protocol.review.pullCommentRecord
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "w891dp-h411dp-land-420dpi")
internal class ComposerSheetsBugsTest : StandInTest() {
    @Test
    fun `the draft chip reveals the public review before sending and can be removed`() = with(stage) {
        val pull = PullDetail("github", projectId = "p", repository = "sam/shop", number = 1, title = "Round once", url = "https://github.com/sam/shop/pull/1", state = "open", headBranch = "fix", baseBranch = "main", createdAt = 1, updatedAt = 2)
        val review = PullComment("review", "review", body = "How about refunds?<!-- hidden -->", createdAt = 3)
        val draft = draft()
        assertTrue(draft.appendExcerpts(listOf(pullCommentRecord(pull, "abc", review)), "My question"))
        val token = composerTokens(draft.string, emptyMap(), emptyMap()).single()
        chip(token, draft, ComposerPlace(host, "t", "p", null, "sam/shop"), ModelCatalog(emptyList(), null), this, Attacher(graph, draft, { host.id }) {}) { sheet(it) }
        until("the quoted text") { sees("How about refunds?") }
        assertFalse(sees("hidden"))
        readCard()
        tap("Remove from message")
        until("only the user's words remain") { draft.string.trim() == "My question" && draft.liveRecords().isEmpty() }
    }

    @Test
    fun `a secret can be added above the keyboard in landscape`() = with(stage) {
        mac.answers["secrets.storePasted"] = { json("""{"file":"/private/key-file"}""") }
        sheet { close -> SecretSheet(host, "t", draft(), PastedSecret("API_KEY", "example"), close) }
        turn(700); keyboard(true); readCard()
        assertTrue(whole("Add to message") && place("Add to message").height > 0)
        tap("Add to message"); until("the reference") { "API_KEY" in draft().string }
    }

    @Test fun `a failed check from an unknown phone stays readable without guessing its project`() = with(stage) {
        val check = PullCheck("Build", "failure")
        val pull = PullDetail("github", projectId = "p", repository = "sam/shop", number = 1, title = "Round once", url = "https://github.com/sam/shop/pull/1", state = "open", headBranch = "fix", headSha = "abc123", baseBranch = "main", createdAt = 1, updatedAt = 2, checks = listOf(check))
        val draft = draft()
        assertTrue(draft.appendExcerpts(listOf(pullCheckRecord(pull, "abc", check, "Assertion failed")), "My question"))
        val token = composerTokens(draft.string, emptyMap(), emptyMap()).single()
        chip(token, draft, ComposerPlace(host, "t", "p", null, "sam/shop"), ModelCatalog(emptyList(), null), this, Attacher(graph, draft, { host.id }) {}) { sheet(it) }
        until("the saved excerpt") { sees("Assertion failed") && sees("abc123") }
        assertFalse(sees("Show original") || sees("Open pull request"))
        tap("Remove from message")
        until("the rest of the draft remains") { draft.string.trim() == "My question" && draft.liveRecords().isEmpty() }
    }
}
