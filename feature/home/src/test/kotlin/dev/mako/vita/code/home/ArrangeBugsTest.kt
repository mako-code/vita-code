package dev.mako.vita.code.home

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalView
import dev.mako.vita.code.ui.HomeFrame
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.SheetHost
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.protocol.HomePart
import dev.mako.vita.protocol.HomeThread
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ThreadShell
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h411dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArrangeBugsTest {
    @Test
    fun `instructions leave room to move a thread in split screen`() {
        val thread = HomeThread("a", ThreadShell("1", "p", "Draft", ModelSelection("c", "m"), createdAt = 100L))
        val sheets = SheetStack()
        sheets.show {
            val graph = LocalGraph.current
            val navigator = LocalNavigator.current
            val view = LocalView.current
            val scope = rememberCoroutineScope()
            val actions = remember { HomeActions(HomeStore.of(graph), HomeUi(), navigator, HomeFrame(), view, scope) }
            ArrangeList(actions, HomeState(), mapOf(HomePart.Pinned to listOf(thread)), Arranged.UntilWork)
        }
        HomeStage { SheetHost(sheets) }.use { stage ->
            stage.font = 2f
            stage.watch(900)
            val handle = stage.places(Regex("^Move Draft$")).values.singleOrNull()
            assertTrue("Handle at $handle in ${stage.words()}", handle != null && handle + 48 <= stage.root.height / stage.density)
        }
    }
}
