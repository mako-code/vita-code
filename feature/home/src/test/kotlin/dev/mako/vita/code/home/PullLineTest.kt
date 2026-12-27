package dev.mako.vita.code.home

import androidx.compose.foundation.layout.Column
import dev.mako.vita.protocol.PullBadge
import dev.mako.vita.protocol.PullRequestLink
import dev.mako.vita.protocol.PullRequestSnapshot
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PullLineTest {
    private fun line(vararg sizes: Float) = HomeStage {
        Column { PullLine(PullBadge(PullRequestLink(repository = "acme/shop", number = 123, url = "u", snapshot = PullRequestSnapshot("open", "Title", additions = 1_234, deletions = 567, reviewDecision = "changes-requested")), 1, false, "open")) { } }
    }.use { stage ->
        for (size in sizes) {
            stage.font = size
            stage.watch(200)
            stage.shot("pull-line-${say(R.string.home_pull_changes).length}-$size")
            for (words in listOf(say(R.string.home_menu_pull, 123), say(R.string.home_pull_changes))) assertTrue("all of “$words” at $size", stage.whole(words))
        }
    }

    @Test
    fun `a pull request and its size can be read at any text size`() = line(1f, 1.3f, 2f)

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-420dpi")
    fun `also in German`() = line(1f, 1.3f, 2f)
}
