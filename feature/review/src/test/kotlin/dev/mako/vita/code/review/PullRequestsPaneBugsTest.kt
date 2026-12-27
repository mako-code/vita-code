package dev.mako.vita.code.review

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import dev.mako.vita.code.review.pull.ProjectTrouble
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PullRequestsPaneBugsTest {
    @Test
    fun `adjacent project errors each have room for a 48 dp tap`() {
        OnePage().use { page ->
            var height = 0
            page.show {
                Column(Modifier.onSizeChanged { height = it.height }) {
                    ProjectTrouble("One", "Offline") {}
                    ProjectTrouble("Two", "Offline") {}
                }
            }
            assertTrue("Two rows took $height px at mdpi", height >= 96)
        }
    }
}
