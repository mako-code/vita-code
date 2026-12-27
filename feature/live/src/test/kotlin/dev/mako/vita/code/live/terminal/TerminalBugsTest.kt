package dev.mako.vita.code.live.terminal

import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.live.FoldingBar
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.live.BarScene
import dev.mako.vita.protocol.HostPlatform
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalBugsTest {
    @Test
    fun `adjacent terminal keys each have a full touch target`() {
        lateinit var root: RootForTest
        val scene = BarScene {
            root = LocalView.current as RootForTest
            KeyBar(HostPlatform.Mac, null, false, {}, {}, {}, {}, {}, {})
        }
        try {
            val nodes = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
            val minimum = 48 * scene.root.resources.displayMetrics.density
            val strip = nodes.first { it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null }
            assertTrue("the arrows must not take every swipe", strip.size.width > 4 * minimum)
            for (name in listOf("Up arrow", "Attach output", "Paste", "Show keyboard")) {
                val key = nodes.first { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(name) == true }
                assertTrue("$name is ${key.size}", key.size.width >= minimum && key.size.height >= minimum)
            }
        } finally {
            scene.end()
        }
    }

    @Test @Config(sdk = [35], qualifiers = "w891dp-h411dp-land-420dpi")
    fun `the keys fold to a line in landscape and come back`() {
        lateinit var root: RootForTest
        var folded by mutableStateOf(false)
        val scene = BarScene {
            root = LocalView.current as RootForTest
            val open = animateFloatAsState(if (folded) 0f else 1f)
            FoldingBar(open, !folded, "Show shortcut keys", { folded = false }, line = { Text("Show shortcut keys", Vita.type.small) }) {
                KeyBar(HostPlatform.Mac, null, false, {}, {}, {}, {}, {}, {}, onFold = { folded = true })
            }
        }
        fun nodes() = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
        fun named(name: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(name) == true }
        try {
            val strip = nodes().first { it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null }
            val fold = named("Hide shortcut keys")!!
            assertTrue("the fold key is always in sight", fold.boundsInRoot.left >= strip.boundsInRoot.right)
            fold.config[SemanticsActions.OnClick].action!!()
            scene.turn(80)
            assertNull("no key is left to touch", named("Escape"))
            val line = named("Show shortcut keys")!!
            assertTrue("the line is ${line.size}", line.size.height < 48 * scene.root.resources.displayMetrics.density)
            line.config[SemanticsActions.OnClick].action!!()
            scene.turn(80)
            assertNotNull(named("Escape"))
        } finally {
            scene.end()
        }
    }
}
