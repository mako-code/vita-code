package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.RepositoryIdentity
import dev.mako.vita.protocol.WireJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is no longer so must not look as if it were. */
class ReviewNowTest {
    private fun review(login: String, state: String, at: Long, confirmed: Boolean? = null, bot: Boolean = false, kind: String = "review") =
        PullComment("$login$at", kind, Actor(login, isBot = bot), createdAt = at, reviewState = state, approvalConfirmed = confirmed)
    private val pull = PullDetail(
        "gitlab", PullCapabilities(reactions = true), projectId = "p", repository = "a/b", number = 7, title = "T", url = "https://gitlab.com/a/b/-/merge_requests/7", state = "open", mergeability = "mergeable",
        headBranch = "h", baseBranch = "main", createdAt = 1, updatedAt = 2,
    )
    private fun said(activity: PullActivity) = verdicts(activity).map { Triple(it.author?.login, it.state, it.outdated) }

    @Test
    fun `an approval counts as long as the host counts it`() {
        val pushed = listOf(PullCommit("x", committedDate = 9))
        // Reset by a push, and given once more after it.
        assertEquals(emptyList<Any>(), said(PullActivity(comments = listOf(review("ann", "APPROVED", 5, confirmed = false)))))
        assertEquals("Ready to merge", standing(pull, PullActivity(comments = listOf(review("ann", "APPROVED", 5, confirmed = false)))).text)
        assertEquals("the host knows better than the dates", listOf(Triple("ann", "APPROVED", false)), said(PullActivity(comments = listOf(review("ann", "APPROVED", 5, confirmed = true)), commits = pushed)))
        assertEquals("a host that says nothing", listOf(Triple("ann", "APPROVED", true)), said(PullActivity(comments = listOf(review("ann", "APPROVED", 5)), commits = pushed)))
        assertEquals("taken back", emptyList<Any>(), said(PullActivity(comments = listOf(review("ann", "APPROVED", 5, confirmed = false), review("ann", "DISMISSED", 6)))))
        assertEquals("one person, however they are written", listOf(Triple("Ann", "CHANGES_REQUESTED", false)), said(PullActivity(comments = listOf(review("ann", "APPROVED", 5), review("Ann", "changes-requested", 6)))))
    }

    @Test
    fun `who approves now is known without the whole history`() {
        val cut = PullActivity(comments = listOf(review("ann", "APPROVED", 5, confirmed = false), review("bob", "COMMENTED", 6)), currentApprovers = listOf(Actor("Ann"), Actor("bob")))
        assertEquals(listOf(Triple("Ann", "APPROVED", false), Triple("bob", "APPROVED", false)), said(cut))
        assertEquals("2 approved", reviewStanding(pull, cut).count)
        assertEquals("Approved by Ann", reviewStanding(pull, cut.copy(currentApprovers = listOf(Actor("Ann")), comments = emptyList())).text)
        val old = WireJson.decodeFromString(PullActivity.serializer(), """{"comments":[{"id":"1","kind":"review","createdAt":"2026-01-01T00:00:00Z","reviewState":"APPROVED"}]}""")
        assertNull(old.currentApprovers)
        assertNull(old.comments.single().approvalConfirmed)
    }

    @Test
    fun `an approval that was taken back stays beside its approval`() {
        val history = PullActivity(comments = listOf(
            review("a", "APPROVED", 1, bot = true), review("b", "CHANGES_REQUESTED", 2, bot = true), review("c", "COMMENTED", 3, bot = true), review("d", "DISMISSED", 4, bot = true), review("e", "DISMISSED", 5),
            review("f", "DISMISSED", 6, kind = "issue-comment"),
        ))
        fun shown(provider: String?) = timeline(history, ActivityFilter(newestFirst = false), provider).entries.map { (it as ActivityEntry.Comment).comment.author!!.login }
        assertEquals(listOf("a", "b", "f"), shown("github"))
        assertEquals(listOf("a", "b", "f"), shown(null))
        assertEquals(listOf("a", "b", "d", "e", "f"), shown("gitlab"))
        assertFalse(mayReact(pull, "review"))
        assertTrue(mayReact(pull, "issue-comment"))
        assertTrue(mayReact(pull.copy(provider = "github"), "review"))
    }

    @Test
    fun `workflows that wait for a person are neither running nor passed`() {
        fun checks(vararg states: String) = states.mapIndexed { index, state -> PullCheck("c$index", state) }
        assertEquals(Standing("1 check needs attention", Tone.Wait, "1 of 3"), checksStanding(checks("success", "action-required", "pending")))
        assertEquals("only counted by the host", Standing("2 checks need attention", Tone.Wait, "2 of 2"), checksStanding(checks("success"), blocked = 2))
        assertEquals(Tone.Wait, checksStanding(emptyList(), blocked = 1).tone)
        assertEquals("Almost there, checks need attention", standing(pull.copy(checks = checks("success"), workflowApprovalsRequired = 1), null).text)
        assertEquals("what failed comes first", Tone.Bad, checksStanding(checks("failure", "action-required")).tone)
        val done = pull.copy(checks = checks("action-required"), workflowApprovalsRequired = 1).withChecks(PullChecks(state = "open", checks = checks("success")))
        assertEquals("approved since", "Ready to merge, checks passed", standing(done, null).text)
    }

    @Test
    fun `a reaction undone at once does not hide what comes later`() {
        val before = listOf(Reaction("heart", 1))
        val undone = mapOf("heart" to Tap(false, saved = true))
        assertEquals(emptyMap<String, Tap>(), undone.unsettled(before))
        assertEquals("not taken yet", 1, mapOf("heart" to Tap(false)).unsettled(before).size)
        val stale = listOf(Reaction("heart", 2, viewerHasReacted = true))
        assertEquals("the host still tells of the first tap", 1, undone.unsettled(stale).size)
        assertEquals(before, stale.withTaps(undone))
        assertEquals(stale, before.withTaps(mapOf("heart" to Tap(true))))
        assertTrue(mapOf("eyes" to Tap(false, saved = true)).unsettled(emptyList()).isEmpty())
    }

    @Test
    fun `a list that failed says so until it has an answer`() {
        fun claim(online: Boolean?, connecting: Boolean = false, answered: Boolean = false, failed: Boolean = true) = listClaim(0, false, listOf(sourceState(online, connecting, answered, failed)))
        assertEquals("asked again", ListClaim.Unsure, claim(online = true))
        assertEquals("over a new connection", ListClaim.Unsure, claim(online = false, connecting = true))
        assertEquals("the first time", ListClaim.Looking, claim(online = false, connecting = true, failed = false))
        assertEquals(ListClaim.Nothing, claim(online = true, answered = true, failed = false))
        val other = sourceState(online = true, connecting = false, answered = false, failed = false)
        assertEquals("another computer is on its first", ListClaim.Looking, listClaim(0, false, listOf(sourceState(true, false, false, true), other)))
    }

    @Test
    fun `addresses written for the page lead where the page would`() {
        val page = "https://github.com/acme/web/pull/7"
        assertEquals("https://github.com/acme/web/blob/abc123/shot.png?raw=true", mediaUrl("../blob/abc123/shot.png?raw=true", Forge.GitHub, page))
        assertEquals("https://github.com/acme/web/issues/3", mediaUrl("../issues/3", Forge.GitHub, page))
        assertEquals("https://github.com/acme/web/issues/3", mediaUrl("../issues/3", Forge.GitHub, "https://github.com/acme/web/issues/9"))
        assertEquals("only GitHub leaves them to the page", "../x.png", mediaUrl("../x.png", Forge.GitLab, "https://gitlab.com/a/b/-/merge_requests/1"))
        for (same in listOf("https://x/a.png", "#why", "docs/a.md")) assertEquals(same, mediaUrl(same, Forge.GitHub, page))
        assertEquals("a page without an address", "../x.png", mediaUrl("../x.png", Forge.GitHub, ""))
    }

    @Test
    fun `a link is read by its own repository, then by the project it stood in`() {
        fun project(id: String, key: String) = ProjectShell(id = id, title = id, workspaceRoot = "/$id", createdAt = 1, repositoryIdentity = RepositoryIdentity(canonicalKey = key, provider = "github"))
        val app = project("app", "github.com/acme/app")
        val web = project("web", "github.com/acme/web")
        val shop = project("shop", "github.com/sam/shop")
        val lab = project("lab", "gitlab.com/a/b")
        val places = listOf("mac" to listOf(app, web), "studio" to listOf(lab, shop))
        fun near(repository: String, near: Pair<String, String>? = null, host: String = "github.com") = projectNear(host, repository, places, near)?.let { it.first to it.second.id }
        assertEquals("its own wins on any computer", "studio" to "shop", near("Sam/Shop", "mac" to "web"))
        assertEquals("borrowed from the page", "mac" to "web", near("else/where", "mac" to "web"))
        assertEquals("not from one on another host", "studio" to "shop", near("else/where", "studio" to "lab"))
        assertEquals("mac" to "app", near("else/where"))
        assertEquals("studio" to "lab", near("x/y", host = "gitlab.com"))
        assertNull(near("x/y", host = "codeberg.org"))
    }
}
