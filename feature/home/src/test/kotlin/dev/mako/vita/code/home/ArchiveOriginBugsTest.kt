package dev.mako.vita.code.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArchiveOriginBugsTest {
    @Test
    fun `an archived thread opens from the touched card`() = StandInMac().use { mac ->
        val row = StandInMac.row("draft", """{"title":"Review draft","archivedAt":"${StandInMac.Then}"}""")
        mac.answers["orchestration.getArchivedShellSnapshot"] = { json("""{"projects":[${mac.projects[0]}],"threads":[$row]}""") }
        var bounds: Rect? = null
        var radius = 0f
        HomeStage(mac) {
            val parent = LocalNavigator.current
            val navigator = remember {
                object : Navigator by parent {
                    override fun open(route: Route, origin: Rect?, originRadius: Float) {
                        bounds = origin
                        radius = originRadius
                    }
                }
            }
            CompositionLocalProvider(LocalNavigator provides navigator) { ArchiveScreen(Route.Archive()) }
        }.use { stage ->
            stage.until("the thread") { stage.sees("Review draft") }
            stage.watch(500)
            val tap = Offset(160f, stage.places(Regex("Review draft")).values.first() + 10f)
            stage.tap(tap)
            assertTrue(bounds?.contains(tap * stage.density) == true)
            assertEquals(CardRound.value * stage.density, radius, 0.01f)
        }
    }
}
