package dev.mako.vita.code

import dev.mako.vita.code.links.LeftOut
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-land-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SharesBugsTest {
    @Test
    fun `long file errors leave room to retry in landscape`() = with(Phone()) {
        turn(600)
        var retried = false
        val errors = (1..20).map { "Could not read file $it" }
        workspace.fromOutside.sheet { close -> LeftOut(errors, errors.size, close) { retried = true } }
        turn(800)
        for (choice in listOf("Close", "Try again")) {
            assertTrue(choice, stops().any { it.clicks && it.says() == choice && it.boundsInRoot.height >= 48 * activity.resources.displayMetrics.density - 1 })
        }
        tap("Try again")
        assertTrue(retried)
        end()
    }
}
