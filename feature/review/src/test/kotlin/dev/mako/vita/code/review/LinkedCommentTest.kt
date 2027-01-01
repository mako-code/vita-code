package dev.mako.vita.code.review

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.mako.vita.code.review.pull.PartPage
import dev.mako.vita.code.review.pull.PullModel
import dev.mako.vita.code.review.pull.PullTarget
import dev.mako.vita.code.ui.PullPart
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.review.Actor
import dev.mako.vita.protocol.review.PullActivity
import dev.mako.vita.protocol.review.PullComment
import dev.mako.vita.protocol.review.PullDetail
import dev.mako.vita.protocol.review.PullRef
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
class LinkedCommentTest {
    private val address = "https://github.com/acme/shop/pull/7"
    private val detail = WireJson.decodeFromString(PullDetail.serializer(), """{"projectId":"p","projectTitle":"Shop","provider":"github","repository":"acme/shop","number":7,"title":"Add it","url":"$address","state":"open","isDraft":false,"headBranch":"feature","baseBranch":"main","body":"","updatedAt":"2026-12-01T00:00:00Z","createdAt":"2026-12-01T00:00:00Z","workspaceRoot":"/a"}""")
    private val talk = PullActivity(comments = (1..40).map { PullComment("c$it", "issue-comment", Actor("ivy"), "Words $it", it * 60_000L, url = "$address#issuecomment-$it") })

    @Test
    fun `a link to a comment brings it into view though the pull request answers last`() = OnePage().use { page ->
        var pull by mutableStateOf<PullDetail?>(null)
        page.show {
            val scope = rememberCoroutineScope()
            val activity = remember { Answer<PullActivity>().also { it.value = talk } }
            val running = remember { mutableStateListOf<String>() }
            val model = remember(pull) { PullModel(PullTarget("a", PullRef("p", null, "acme/shop", 7)), null, true, true, true, Answer(), activity, Answer(), Answer(), pull, null, false, true, running, page.graph, page, scope) }
            PartPage(Route.PullRequest("a", "p", "acme/shop", 7, url = "$address#issuecomment-10", part = PullPart.Activity), model, "Add it", null)
        }
        assertFalse(page.words().any { it.startsWith("Words") })
        pull = detail
        page.until { "Words 10" in page.words() }
        // It is still there once everything has come to rest.
        page.turn()
        assertTrue("on screen: ${page.words()}", "Words 10" in page.words())
        assertFalse("on screen: ${page.words()}", "Words 40" in page.words())
    }

    @Test fun `a phone quote finds its comment by provider id without a link`() = OnePage().use { page ->
        page.show {
            val scope = rememberCoroutineScope()
            val activity = remember { Answer<PullActivity>().also { it.value = talk; it.fresh = true } }
            val read = remember { Answer<PullDetail>().also { it.value = detail; it.fresh = true } }
            val running = remember { mutableStateListOf<String>() }
            val model = remember { PullModel(PullTarget("a", PullRef("p", null, "acme/shop", 7)), null, true, true, true, read, activity, Answer(), Answer(), detail, null, false, true, running, page.graph, page, scope) }
            PartPage(Route.PullRequest("a", "p", "acme/shop", 7, part = PullPart.Activity, commentId = "c10", fromContext = true), model, "Add it", null)
        }
        page.until { "Words 10" in page.words() }
        page.turn()
        assertTrue("Words 10" in page.words())
        assertFalse("Words 40" in page.words())
    }
}
