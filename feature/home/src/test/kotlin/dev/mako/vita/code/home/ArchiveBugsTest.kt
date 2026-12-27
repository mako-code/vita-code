package dev.mako.vita.code.home

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArchiveBugsTest {
    @Test
    fun `a filter for a missing computer can be cleared with only one left`() = StandInMac().use { mac ->
        mac.answers["orchestration.getArchivedShellSnapshot"] = { json("""{"projects":[],"threads":[]}""") }
        HomeStage(mac) { ArchiveScreen(Route.Archive("gone")) }.use { stage ->
            stage.watch(600)
            stage.press("Filter and more, on")
            stage.watch(600)
            assertTrue(stage.words().toString(), stage.sees("All computers"))
            stage.press("All computers")
            stage.watch(300)
            assertTrue(stage.places(Regex("^Filter and more$")).isNotEmpty())
        }
    }
}
