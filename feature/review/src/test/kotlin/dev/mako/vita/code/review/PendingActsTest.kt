package dev.mako.vita.code.review

import android.app.Application
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import dev.mako.vita.code.review.pull.PullListModel
import dev.mako.vita.code.review.pull.PullRow
import dev.mako.vita.protocol.review.PlacedPull
import dev.mako.vita.protocol.review.PullEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What was asked of a host and has not happened is said where it was asked for. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PendingActsTest {
    @Test fun `only what has not been sent can be cancelled`() {
        val waiting = PendingAct("Edit description", "shop #1")
        assertTrue(waiting.cancel())
        assertFalse("its turn comes for nothing", waiting.send())
        val sent = PendingAct("Edit description", "shop #1")
        assertTrue(sent.send())
        assertFalse(sent.cancel())
        assertEquals(PendingAct.Stage.Sent, sent.stage)
    }

    @Test fun `a new attempt replaces the failure before it and nothing that is on its way`() {
        val acts = mutableListOf<PendingAct>()
        val first = acts.begin(PendingAct("Close", "shop #1")).also { it.fail("No answer") }
        val second = acts.begin(PendingAct("Close", "shop #1"))
        assertFalse(first in acts)
        acts.begin(PendingAct("Reopen", "shop #1"))
        assertEquals(second, acts.first())
        assertEquals(2, acts.size)
    }

    @Test fun `a failure names its target, its time and its reason until it is dismissed`() = OnePage().use { page ->
        val acts = mutableStateListOf<PendingAct>()
        val act = PendingAct("Merge pull request", "shop #218  ·  Studio Mac", System.currentTimeMillis() - 5 * 60_000).also { it.fail("The connection was lost.") }
        acts.begin(act)
        page.show { PendingActs(acts) }
        val said = page.words()
        assertTrue("$said", "Merge pull request" in said && "shop #218  ·  Studio Mac" in said && said.any { "5 min" in it && "The connection was lost." in it })
        assertFalse("what was sent is not kept back any more", say(R.string.review_pending_drop) in said)
        page.tap(say(R.string.review_dismiss))
        page.frames()
        assertTrue(acts.isEmpty())
    }

    @Test fun `what waits can be kept from being sent`() = OnePage().use { page ->
        val acts = mutableStateListOf<PendingAct>()
        val act = acts.begin(PendingAct("Edit description", "shop #218", System.currentTimeMillis() - 60_000))
        page.show { PendingActs(acts) }
        page.tap(say(R.string.review_pending_drop))
        page.frames()
        assertTrue(act.cancelled && acts.isEmpty())
    }

    @Test fun `a row out of reach says so before it is opened`() = OnePage().use { page ->
        val entry = PullEntry(provider = "github", host = "github.com", projectId = "p", repository = "acme/shop", number = 1, title = "Title", url = "u", state = "open", createdAt = 1, updatedAt = 1)
        page.show { PullRow(PlacedPull("a", entry), null, PullListModel(review(), page.graph.scope), Modifier) }
        assertTrue("${page.words()}", page.words().any { it.startsWith("acme/shop") && say(R.string.review_offline) in it })
    }
}
