package dev.mako.vita.code.review

import dev.mako.vita.code.data.Prefs
import dev.mako.vita.protocol.review.IssueFilters
import dev.mako.vita.protocol.review.PullFilters
import dev.mako.vita.protocol.review.PullListControls
import dev.mako.vita.protocol.review.SavedIssueView
import dev.mako.vita.protocol.review.SavedPullView
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SavedViewsTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `saved views are there again after a restart`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val file = File(folder.root, "prefs.json")
        val pulls = listOf(SavedPullView("1", "Mine", "a", PullListControls(state = "merged", filters = PullFilters(labels = listOf(listOf("bug")), author = "me")), "crash"))
        val issues = listOf(SavedIssueView("2", "Bugs", null, IssueFilters(labels = listOf("bug"), sort = "created"), ""))
        Prefs(file, scope).let { it[ReviewPrefs.pullViews] = pulls; it[ReviewPrefs.issueViews] = issues }
        val limit = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < limit && !(file.exists() && "Bugs" in file.readText())) Thread.sleep(20)
        val again = Prefs(file, scope)
        assertEquals(pulls, again[ReviewPrefs.pullViews])
        assertEquals(issues, again[ReviewPrefs.issueViews])
        scope.cancel()
    }
}
