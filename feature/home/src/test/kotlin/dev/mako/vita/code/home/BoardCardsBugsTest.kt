package dev.mako.vita.code.home

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalView
import dev.mako.vita.code.data.ThreadRowLayout
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalHomeFrame
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.theme.Vita
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BoardCardsBugsTest {
    @Test
    fun `the next card says what tapping a project will do at large type`() = HomeStage {
        val store = HomeStore.of(LocalGraph.current)
        val ui = HomeUi()
        val nav = LocalNavigator.current
        val actions = HomeActions(store, ui, nav, LocalHomeFrame.current, LocalView.current, rememberCoroutineScope())
        val colors = Vita.colors
        val parts = HomeParts(store, ui, actions, MenuMaker(actions, nav, LocalMenus.current, { colors }), nav, ThreadRowLayout.Default)
        NextCard(HomeState(places = listOf(StartPlace("a", "p", "Project", ProjectMark("P")))), parts)
    }.use { stage ->
        stage.font = 2f
        stage.watch(200)
        assertTrue(stage.words().toString(), stage.whole(say(R.string.home_board_start)))
    }
}
