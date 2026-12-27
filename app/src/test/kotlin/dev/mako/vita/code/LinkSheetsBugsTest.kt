package dev.mako.vita.code

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.StandInMac
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w640dp-h300dp-land-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LinkSheetsBugsTest {
    @Test
    fun `a missing repository leaves all three choices within reach`() = StandInMac().use { mac ->
        with(Phone()) {
            join(mac)
            follow("https://app.t3.codes/new?prompt=Check&repo=nobody/${"long-name-".repeat(9)}project")
            until("the question") { sees("You don’t have nobody/") }
            turn(600)
            stops().lastOrNull { it.config.getOrNull(SemanticsActions.ScrollBy) != null }
                ?.config?.get(SemanticsActions.ScrollBy)?.action?.invoke(0f, 2000f)
            turn(800)
            for (choice in listOf("Add the repository", "Start without a project", "Cancel")) {
                assertTrue(choice, stops().any { it.clicks && it.says() == choice && it.boundsInRoot.height >= it.size.height - 1 })
            }
            tap("Cancel")
            end()
        }
    }
}
