package dev.mako.vita.code.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.sign.Face
import dev.mako.vita.code.ui.sign.SignChoice
import dev.mako.vita.code.ui.sign.SignKind
import dev.mako.vita.code.ui.sign.TileProject
import dev.mako.vita.code.ui.sign.TilePrefs
import dev.mako.vita.code.ui.sign.TileShow
import dev.mako.vita.code.ui.sign.editSign
import dev.mako.vita.code.ui.sign.tile
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.protocol.ProjectIcon
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.Shell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the tiles show, and the sign of one project, by touch and by what TalkBack hears. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TilePageTest {
    private val names = listOf("Pocket", "lantern", "Ember", "Arbor", "violet")
    private fun project(name: String, icon: ProjectIcon? = null) = ProjectShell(name, name, workspaceRoot = "/code/$name", projectIcon = icon, createdAt = 10L - names.indexOf(name))

    private fun Graph.signed() {
        settledMac()
        environments.connections.value!!.single().set("_shell", Shell(sequence = 1, projects = names.associateWith { project(it, ProjectIcon("emoji", emoji = "🛡️").takeIf { _ -> it == "violet" }) }, live = true))
        val sets = listOf(WaveSet.Aurora, WaveSet.Dusk, WaveSet.Lagoon, WaveSet.Coral)
        names.zip(sets).forEach { (name, set) -> tiles.choose(listOf(project(name).tile("mac")!!), SignChoice(SignKind.Wave, set)) }
    }

    private class Catching : Navigator {
        var sheet by mutableStateOf<(@Composable (() -> Unit) -> Unit)?>(null)
        override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) { sheet = content }
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    private fun StrandPage.nodes(): List<SemanticsNode> = semantics.semanticsOwner.getAllSemanticsNodes(true)
    private fun SemanticsNode.words() = (config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + listOfNotNull(config.getOrNull(SemanticsProperties.StateDescription))).joinToString(" ")
    private fun StrandPage.touch(name: String) {
        nodes().first { name == it.words() && it.config.getOrNull(SemanticsActions.OnClick) != null }.config[SemanticsActions.OnClick].action!!()
        ready()
    }

    @Test fun `theme previews settle and the three modes make a single choice`() {
        val page = StrandPage { AppearancePage(null) }
        try {
            page.turn(32)
            val names = listOf("System", "Light", "Dark")
            fun checkMode(mode: String) {
                val choices = page.nodes().filter { it.words() in names && SemanticsActions.OnClick in it.config }
                assertEquals(names, choices.map { it.words() })
                assertEquals(mode, choices.single { it.config.getOrNull(SemanticsProperties.Selected) == true }.words())
                page.turn(280)
                assertTrue("The preview should stop requesting frames", page.rests)
            }
            checkMode("System")
            page.touch("Dark")
            assertFalse("The new preview should animate", page.rests)
            checkMode("Dark")
        } finally {
            page.end()
        }
    }

    @Test fun `every choice is one touch, and says that it is chosen`() {
        val page = StrandPage(prepare = { signed() }) { Settings(Spot.Tile.link) }
        page.ready()
        fun chosen() = page.nodes().filter { it.config.getOrNull(SemanticsProperties.Selected) == true }.map { it.words() }
        assertEquals(listOf("Animated project icon"), chosen())
        page.touch("State")
        assertEquals(TileShow.State, page.graph.prefs[TilePrefs.show])
        assertEquals(listOf("State"), chosen())
        assertTrue("the steps on a tile are not read out", page.nodes().none { "5/8" in it.words() })
        page.touch("Letter")
        assertTrue("nor is a letter", page.nodes().none { it.words() == "P" })
        page.end()
    }

    @Test fun `the sign of one project is chosen for all its checkouts`() {
        val catching = Catching()
        val checkouts = listOf("mac", "laptop").map { project("violet", ProjectIcon("emoji", emoji = "🛡️")).tile(it)!! }
        val page = StrandPage(prepare = { settledMac() }) { Editor(catching, checkouts) }
        page.ready()
        fun faces(): List<Face> = checkouts.map(page.graph.tiles::face)
        assertEquals("what was set in T3 comes first", List(2) { Face.Glyph("🛡️") }, faces())
        page.touch("Wave")
        page.touch("Colors 2 of 24")
        assertEquals(List(2) { WaveSet.Coral }, faces().map { (it as Face.Wave).sign.set })
        val before = faces()
        page.touch("Shape 3 of 6")
        assertTrue("another shape in the same colors", faces() != before && (faces().first() as Face.Wave).sign.set == WaveSet.Coral)
        page.touch("Emoji")
        page.touch("🌊")
        assertEquals(List(2) { Face.Glyph("🌊") }, faces())
        page.touch("Same as other projects")
        assertEquals(List(2) { Face.Glyph("🛡️") }, faces())
        assertFalse("and there is nothing left to take back", page.nodes().any { it.words() == "Same as other projects" && it.config.getOrNull(SemanticsActions.OnClick) != null && page.graph.prefs[TilePrefs.choices].isNotEmpty() })
        page.end()
    }

    @Composable private fun Editor(catching: Catching, checkouts: List<TileProject>) = CompositionLocalProvider(LocalNavigator provides catching) {
        androidx.compose.runtime.LaunchedEffect(Unit) { catching.editSign(checkouts) }
        Column(Modifier.fillMaxSize().background(Vita.colors.sheet)) { catching.sheet?.invoke { } }
    }

    private fun shot(name: String, dark: Boolean = true, font: Float = 1f, rtl: Boolean = false, show: TileShow = TileShow.SignProgress, prepare: Graph.() -> Unit = {}, content: @Composable () -> Unit = { Settings(Spot.Tile.link) }) {
        val page = StrandPage(dark, font, rtl, { signed(); prefs[TilePrefs.show] = show; prepare() }) { Box(Modifier.fillMaxSize()) { content() } }
        page.ready(); page.turn(60); page.shot("t-$name"); page.end()
    }

    @Test fun pictures() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        TileShow.entries.forEach { shot("set-${it.name.lowercase()}", show = it) }
        shot("set-light", dark = false)
        shot("set-light-state", dark = false, show = TileShow.State)
        shot("set-own", prepare = { prefs[DevicePrefs.threadRowLayout] = mapOf("top" to listOf("projectIcon", "title", "time"), "bottom" to listOf("projectName", "branch", "spacer", "agents")) })
    }

    @Test fun edits() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        fun edit(name: String, project: String, dark: Boolean = true, font: Float = 1f, prepare: Graph.() -> Unit = {}) =
            shot("edit-$name", dark, font, prepare = prepare) { Editor(androidx.compose.runtime.remember { Catching() }, listOf(project(project).tile("mac")!!)) }
        edit("wave", "Pocket")
        edit("wave-light", "Pocket", dark = false)
        edit("wave-large", "Pocket", font = 2f)
        edit("emoji", "violet", prepare = { tiles.choose(listOf(project("violet").tile("mac")!!), SignChoice(SignKind.Emoji)) })
        edit("letter", "lantern", prepare = { tiles.choose(listOf(project("lantern").tile("mac")!!), SignChoice(SignKind.Letter)) })
        shot("projects") { Settings(SettingsPages.Projects) }
    }

    @Test @Config(sdk = [35], qualifiers = "de-w360dp-h800dp-420dpi") fun other() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        shot("set-de")
        shot("set-large", font = 2f)
        shot("set-rtl", rtl = true)
    }
}
