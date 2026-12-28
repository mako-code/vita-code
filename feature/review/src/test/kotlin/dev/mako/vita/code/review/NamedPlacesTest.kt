package dev.mako.vita.code.review

import android.app.Application
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Before
import org.robolectric.RuntimeEnvironment
import dev.mako.vita.code.review.file.draftName
import dev.mako.vita.code.review.file.removal
import dev.mako.vita.code.review.issue.issueName
import dev.mako.vita.code.review.work.Branch
import dev.mako.vita.code.review.work.Uncommitted
import dev.mako.vita.code.review.work.localPlace
import dev.mako.vita.protocol.review.IssueEntry
import dev.mako.vita.protocol.review.IssueScope
import dev.mako.vita.protocol.review.IssueState
import dev.mako.vita.protocol.review.WorkSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Things that look alike say which one they are. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NamedPlacesTest {
    @Before fun language() {
        val app = RuntimeEnvironment.getApplication()
        Language.start(app, Prefs(app.filesDir.resolve("prefs.json"), CoroutineScope(Dispatchers.Unconfined)))
    }

    private fun issue(scope: String, key: String = "#7", tracker: String = "github", host: String = "github.com") = IssueEntry("p", "", tracker, host, scope, key.removePrefix("#"), key, "Title", "u", state = IssueState("open", "Open"), createdAt = 1, updatedAt = 1)
    private fun place(scope: String, host: String? = "github.com") = IssueScope("p", "github", host, scope)

    @Test fun `an issue names as much of its place as tells it apart`() {
        val shop = issue("acme/shop")
        assertEquals("shop #7", issueName(shop, emptyList()))
        assertEquals("its own place is no other", "shop #7", issueName(shop, listOf(place("Acme/Shop"), place("acme/shop", null), place("acme/api"))))
        assertEquals("acme/shop #7", issueName(shop, listOf(place("acme/shop"), place("omar/shop"))))
        assertEquals("github.com/acme/shop #7", issueName(shop, listOf(place("acme/shop"), place("acme/shop", "git.acme.dev"))))
        assertEquals("Linear OPS-3", issueName(issue("OPS", "OPS-3", "linear", "linear.app"), emptyList()))
    }

    @Test fun `local changes say what they are compared with`() {
        val local = say(R.string.review_local)
        fun git(base: String?, head: String?) = WorkSource("w", "branch-range", "Branch", baseRef = base, headRef = head)
        assertEquals("$local  ·  main → feature", localPlace(Branch, git("main", "feature"), null))
        assertEquals("a detached name is no branch", "$local  ·  main → feature", localPlace(Branch, git("main", "HEAD"), "feature"))
        assertEquals("$local  ·  ${say(R.string.review_no_base)}", localPlace(Branch, git(null, "feature"), null))
        assertEquals("$local  ·  feature", localPlace(Uncommitted, null, "feature"))
        assertEquals(local, localPlace("turn:3", null, null))
    }

    @Test fun `removing a file names the message it leaves, and asks first`() {
        assertEquals(say(R.string.review_remove_from_chat, "Checkout"), draftName("thread:a/t", "Checkout"))
        assertEquals(say(R.string.review_remove_from_task), draftName("task:1", null))
        assertEquals(say(R.string.review_remove_from_draft), draftName("thread:a/t", null))
        var removed = 0
        val entry = removal("plan.pdf", draftName("task:1", null)) { removed++ }
        assertTrue("plan.pdf" in entry.question)
        assertEquals("nothing happens before the answer", 0, removed)
        entry.run()
        assertEquals(1, removed)
    }
}
