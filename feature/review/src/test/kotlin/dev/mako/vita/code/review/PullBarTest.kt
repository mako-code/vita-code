package dev.mako.vita.code.review

import android.app.Application
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.geometry.Rect
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.review.pull.PullModel
import dev.mako.vita.code.review.pull.PullTarget
import dev.mako.vita.code.review.pull.changesForm
import dev.mako.vita.code.review.pull.pullForm
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.protocol.review.Actor
import dev.mako.vita.protocol.review.MergeAllowed
import dev.mako.vita.protocol.review.PullCapabilities
import dev.mako.vita.protocol.review.PullCheck
import dev.mako.vita.protocol.review.PullDetail
import dev.mako.vita.protocol.review.PullPermissions
import dev.mako.vita.protocol.review.PullRef
import dev.mako.vita.protocol.review.ReviewAbility
import dev.mako.vita.protocol.review.mergeMethod
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the bar of a pull request offers. White is Merge only when it can be merged. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PullBarTest {
    private object Nowhere : Navigator {
        override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    private val actions = listOf("merge", "ready", "draft", "close", "reopen", "delete-branch")
    private val verdicts = listOf("comment", "approve")
    private val open = PullDetail(
        "github", PullCapabilities(comment = true, actions = actions, mergeMethods = listOf("squash"), deleteBranch = true, review = ReviewAbility(true, null, true, true, verdicts)),
        PullPermissions(actions = actions, comment = true, verdicts = verdicts),
        "p", "Shop", "", "acme/shop", 218, "Title", "", "https://github.com/acme/shop/pull/218", Actor("me"), "open", mergeability = "mergeable", headBranch = "a", baseBranch = "main",
        createdAt = 0, updatedAt = 0, checks = listOf(PullCheck("build", "success")), mergeCapabilities = MergeAllowed(true, true, true), viewer = "me",
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val graph by lazy { Graph(RuntimeEnvironment.getApplication(), scope) }

    @After fun close() = scope.cancel()

    private fun model(pull: PullDetail?, writes: Boolean = true) =
        PullModel(
            PullTarget("a", PullRef("p", null, "acme/shop", 218)), null, true, writes, true, Answer(), Answer(), Answer(), Answer(), pull, null, false, false, mutableStateListOf(),
            graph, Nowhere, scope,
        )

    private val bar get() = FromBar(Nowhere, View(RuntimeEnvironment.getApplication()), Menus()) { 0 }

    /** The words of the second and the white action. */
    private fun offers(pull: PullDetail?, drafts: Int = 0, writes: Boolean = true): Pair<String?, String?> {
        val form = pullForm(model(pull, writes), drafts, pull?.let { mergeMethod(it, null, null, null) }, Nowhere, bar) as DockForm.Actions
        assertEquals("Ask the agent", form.field?.name)
        return form.second?.name to form.main?.name
    }

    @Test fun `merges only what can be merged`() {
        assertEquals("Review" to "Merge", offers(open))
        assertEquals("not without the right to", null to "Review", offers(open, writes = false))
        assertEquals("not before it is approved", null to "Review", offers(open.copy(reviewDecision = "review-required")))
        assertEquals("not against a reviewer", null to "Review", offers(open.copy(reviewDecision = "changes-requested")))
        assertEquals("not while the reader is asked for a review", null to "Review", offers(open.copy(author = Actor("lena"), reviewers = listOf(Actor("me")))))
        assertEquals("not twice", null to "Review", offers(open.copy(autoMergeEnabled = true)))
    }

    @Test fun `an unresolved thread arriving while confirmation is open still blocks the merge`() {
        val permissions = actions + "enable-auto-merge"
        val current = open.copy(
            capabilities = open.capabilities.copy(actions = permissions),
            viewerPermissions = open.viewerPermissions.copy(actions = permissions),
            autoMergeEnabled = false,
        )
        val model = model(current)
        assertNull(model.mergeProblem("squash", current.headSha, false))
        val blocked = current.copy(unresolvedThreadsBlockMerge = true)
        model.detail.value = blocked
        assertEquals(null to "Review", offers(blocked))
        assertEquals("Resolve all review threads before merging.", model.mergeProblem("squash", current.headSha, false))
        assertNull(model.mergeProblem("squash", current.headSha, true))
        model.detail.value = current.copy(headSha = "later")
        assertEquals(say(R.string.review_changed_meanwhile), model.mergeProblem("squash", current.headSha, false))
    }

    @Test fun `offers the next step instead`() {
        assertEquals("Review" to "Fix checks", offers(open.copy(checks = listOf(PullCheck("build", "failure")))))
        assertEquals("Review" to "Fix conflicts", offers(open.copy(mergeability = "conflicting")))
        assertEquals("Review" to "Mark ready", offers(open.copy(isDraft = true)))
        assertEquals("Review" to "Reopen", offers(open.copy(state = "closed")))
        assertEquals(null to "Review", offers(open.copy(state = "merged")))
        assertEquals("a review that was begun comes first", "Review" to "Finish review", offers(open, drafts = 1))
    }

    @Test fun `a saved copy cannot be merged before the computer has answered`() {
        val model = model(open)
        fun merge() = (pullForm(model, 0, "squash", Nowhere, bar) as DockForm.Actions).main!!
        assertEquals("Merge" to false, merge().let { it.name to it.enabled })
        model.detail.fresh = true
        assertEquals("Merge" to true, merge().let { it.name to it.enabled })
    }

    @Test fun `stands still while the pull request loads`() = assertEquals("Review" to null, offers(null))

    @Test fun `finishes the review where it is read`() {
        fun main(model: PullModel) = (changesForm(model, { null }, { }, bar) as DockForm.Actions).main?.name
        assertEquals("Finish review", main(model(open)))
        assertNull(main(model(open, writes = false)))
    }
}
