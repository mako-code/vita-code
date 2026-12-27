package dev.mako.vita.code.review

import android.app.Application
import dev.mako.vita.code.review.pull.readiness
import dev.mako.vita.protocol.review.Actor
import dev.mako.vita.protocol.review.Forge
import dev.mako.vita.protocol.review.MergeAllowed
import dev.mako.vita.protocol.review.MergeQueue
import dev.mako.vita.protocol.review.PullActivity
import dev.mako.vita.protocol.review.PullCapabilities
import dev.mako.vita.protocol.review.PullCheck
import dev.mako.vita.protocol.review.PullComment
import dev.mako.vita.protocol.review.PullDetail
import dev.mako.vita.protocol.review.PullPermissions
import dev.mako.vita.protocol.review.ReviewWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** One summary says whether a pull request can be merged, and names everything in the way at once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReadinessTest {
    private val words get() = ReviewWords.current
    private val open = PullDetail(
        "github", PullCapabilities(actions = listOf("merge"), mergeMethods = listOf("squash")), PullPermissions(actions = listOf("merge")), "p", repository = "acme/shop", number = 218, title = "Title",
        url = "https://github.com/acme/shop/pull/218", state = "open", mergeability = "mergeable", headBranch = "a", baseBranch = "main", createdAt = 0, updatedAt = 0, mergeCapabilities = MergeAllowed(squash = true),
    )

    private fun of(pull: PullDetail, activity: PullActivity? = null, online: Boolean = true, mayWrite: Boolean = true, stack: String? = null) = readiness(pull, activity, online, mayWrite, stack, Forge.of("github"))
    private fun PullDetail.blockers(activity: PullActivity? = null) = of(this, activity)!!.blockers.map { it.text }

    @Test fun `nothing in the way is said as that`() {
        val ready = of(open)!!
        assertEquals(words.readyToMerge(), ready.title)
        assertTrue(ready.blockers.isEmpty())
    }

    @Test fun `every blocker is listed, and not only the first`() {
        val pull = open.copy(
            mergeability = "conflicting", unresolvedThreadsBlockMerge = true, reviewDecision = "changes-requested",
            checks = listOf(PullCheck("build", "failure"), PullCheck("lint", "pending"), PullCheck("deploy", "action-required")),
        )
        val against = PullActivity(comments = listOf(PullComment("1", "review", Actor("ivy"), createdAt = 1, reviewState = "CHANGES_REQUESTED")))
        assertEquals(listOf(words.blockConflicts("main"), words.askedForChanges("ivy"), words.checksFailing(1), words.checksNeedAttention(1), words.checksRunning(), words.blockThreads()), pull.blockers(against))
        assertEquals(words.notReady(), of(pull)!!.title)
    }

    @Test fun `a check that is not required holds up nothing`() {
        assertEquals(emptyList<String>(), open.copy(checks = listOf(PullCheck("coverage", "failure", required = false))).blockers())
        assertEquals(listOf(words.checksFailing(1)), open.copy(checks = listOf(PullCheck("build", "failure", required = true))).blockers())
    }

    @Test fun `what this phone, this account and the connection cannot do is explained`() {
        assertEquals(listOf(words.blockReadOnly()), of(open, mayWrite = false)!!.blockers.map { it.text })
        assertEquals(listOf(words.blockAccount()), open.copy(viewerPermissions = PullPermissions()).blockers())
        assertEquals(listOf(say(R.string.review_merge_offline)), of(open, online = false, stack = "Checking")!!.blockers.map { it.text })
        assertEquals(listOf("Checking"), of(open, stack = "Checking")!!.blockers.map { it.text })
    }

    @Test fun `what is over needs no getting ready`() {
        for (pull in listOf(open.copy(state = "merged"), open.copy(state = "closed"), open.copy(mergeQueue = MergeQueue("queued", 2)))) assertNull(of(pull))
    }
}
