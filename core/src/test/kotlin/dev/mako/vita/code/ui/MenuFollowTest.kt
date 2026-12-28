package dev.mako.vita.code.ui

import android.app.Application
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.MenuHost
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A menu that grows out of something on the keyboard, which goes away as it opens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w448dp-h997dp-480dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MenuFollowTest {
    private val menus = Menus()
    private lateinit var line: Origin
    private lateinit var room: Showroom
    @After fun end() { if (::room.isInitialized) room.end() }

    private fun keyboard(tall: Int) = ViewCompat.dispatchApplyWindowInsets(room.root as View, WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, tall)).setVisible(WindowInsetsCompat.Type.ime(), tall > 0).build())

    /** Where the words of the menu are, from the top. */
    private fun words() = room.root.semanticsOwner.unmergedRootSemanticsNode.let { root ->
        fun all(node: androidx.compose.ui.semantics.SemanticsNode): List<androidx.compose.ui.semantics.SemanticsNode> = listOf(node) + node.children.flatMap(::all)
        all(root).last { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == "Tidy the commits" } == true }.boundsInRoot
    }

    private fun show() {
        room = Showroom {
            VitaTheme(true) {
                MenuHost(menus) {
                    Box(Modifier.fillMaxSize().background(Vita.colors.ground).windowInsetsPadding(WindowInsets.ime)) {
                        line = rememberOrigin(20.dp, 0.dp)
                        Box(Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = 90.dp).fillMaxWidth().height(48.dp).background(Vita.colors.sheet).menuOrigin(line)) { Text("Tidy the com…", Vita.type.label) }
                    }
                }
            }
        }
        room.millis(200)
    }

    private fun open() = menus.open(Menu(MenuHead("Now"), content = { Box(Modifier.fillMaxWidth().height(120.dp).padding(20.dp)) { Text("Tidy the commits", Vita.type.row) } }), line)

    @Test
    fun `it stands where the line is once the keyboard has gone`() {
        show()
        open(); room.millis(900); room.shot("follow-plain")
        val wanted = words()
        room.back(); room.millis(700)

        keyboard(1_100); room.millis(300)
        open(); room.millis(60)
        assertTrue("it grows out of the line above the keyboard", words().top < wanted.top - 600)
        for (step in 9 downTo 0) { keyboard(110 * step); room.frames(3) }
        room.millis(900); room.shot("follow-after")
        assertEquals("as without a keyboard", wanted.top, words().top, 2f)
        assertEquals(wanted.left, words().left, 2f)
        room.back(); room.millis(700)
        assertTrue(!menus.isOpen)
    }
}
