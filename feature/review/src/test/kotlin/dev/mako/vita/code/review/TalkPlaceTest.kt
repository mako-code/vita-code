package dev.mako.vita.code.review

import android.app.Application
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import dev.mako.vita.code.review.pull.PartPage
import dev.mako.vita.code.review.pull.PullModel
import dev.mako.vita.code.review.pull.PullTarget
import dev.mako.vita.code.review.pull.nextUnresolved
import dev.mako.vita.code.review.pull.placeIn
import dev.mako.vita.code.review.pull.unresolved
import dev.mako.vita.code.ui.PullPart
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.review.ActivityEntry
import dev.mako.vita.protocol.review.Actor
import dev.mako.vita.protocol.review.Discussion
import dev.mako.vita.protocol.review.PullActivity
import dev.mako.vita.protocol.review.PullComment
import dev.mako.vita.protocol.review.PullCommit
import dev.mako.vita.protocol.review.PullDetail
import dev.mako.vita.protocol.review.PullRef
import dev.mako.vita.protocol.review.ThreadComment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A long history can be filtered without losing the place in it, and what is not settled is one touch away. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
class TalkPlaceTest {
    private val address = "https://github.com/acme/shop/pull/7"
    private fun thread(id: String, at: Int, resolved: Boolean = false, bot: Boolean = false) = Discussion(id, "a.kt", 1, isResolved = resolved, comments = listOf(ThreadComment("in $id", Actor("ivy", isBot = bot), "Thread $id", at * 60_000L)))
    private val talk = PullActivity(
        comments = (1..40).map { PullComment("c$it", "issue-comment", Actor("ivy"), "Words $it", it * 60_000L, url = "$address#issuecomment-$it") },
        reviewThreads = listOf(thread("early", 3), thread("settled", 20, resolved = true), thread("bot", 37, bot = true)),
        commits = (1..30).map { PullCommit("$it".padStart(8, '0'), "Commit $it", it * 60_000L + 1) },
    )

    @Test fun `goes from one open discussion to the next and round again`() {
        val open = unresolved(talk, newestFirst = true)
        assertEquals(listOf("thread:bot", "thread:early"), open.map { it.key })
        fun next(last: String?, at: Int?) = nextUnresolved(open, last, at?.let { it * 60_000L }, newestFirst = true)?.key
        assertEquals("from the head of the page", "thread:bot", next(null, null))
        assertEquals("below what is read", "thread:early", next(null, 10))
        assertEquals("nothing is left below", "thread:bot", next(null, 2))
        assertEquals("thread:early", next("thread:bot", 37))
        assertEquals("thread:bot", next("thread:early", 3))
        assertNull(nextUnresolved(emptyList(), null, null, true))
    }

    @Test fun `an entry the filter took away is stood in for by its neighbor`() {
        val entries = talk.commits.map { ActivityEntry.Commit(it) }
        assertEquals(9, placeIn(entries, "comment:c10", 10 * 60_000L))
        assertEquals(4, placeIn(entries, entries[4].key, 0))
        assertNull(placeIn(emptyList(), "comment:c10", 0))
    }

    @Test fun `filters keep the place, and an open discussion is found though it is hidden`() = OnePage().use { page ->
        val detail = PullDetail("github", projectId = "p", repository = "acme/shop", number = 7, title = "Add it", url = address, state = "open", headBranch = "a", baseBranch = "main", createdAt = 0, updatedAt = 0)
        page.show {
            val scope = rememberCoroutineScope()
            val activity = remember { Answer<PullActivity>().also { it.value = talk } }
            val running = remember { mutableStateListOf<String>() }
            val model = remember { PullModel(PullTarget("a", PullRef("p", null, "acme/shop", 7)), null, true, true, true, Answer(), activity, Answer(), Answer(), detail, null, false, true, running, page.graph, page, scope) }
            PartPage(Route.PullRequest("a", "p", "acme/shop", 7, url = "$address#issuecomment-15", part = PullPart.Activity), model, "Add it", null)
        }
        page.until { "Words 15" in page.words() }
        page.tap(say(R.string.review_commits_only))
        page.until { "Commit 15" in page.words() || "Commit 14" in page.words() }
        page.frames()
        assertTrue("near where it was: ${page.words()}", "Commit 15" in page.words() || "Commit 14" in page.words())
        page.tap(say(R.string.review_everything))
        page.until { "Words 15" in page.words() }
        page.frames()
        assertTrue("back where it was: ${page.words()}", "Words 15" in page.words())

        page.tap(say(R.string.review_commits_only))
        page.until { page.words().any { it.startsWith("Commit ") } }
        page.frames()
        assertFalse("Thread early" in page.words())
        page.tap(sayCount(R.plurals.review_next_unresolved, 2))
        page.until { "Thread early" in page.words() }
        assertTrue("${page.words()}", "Thread early" in page.words())
    }
}
