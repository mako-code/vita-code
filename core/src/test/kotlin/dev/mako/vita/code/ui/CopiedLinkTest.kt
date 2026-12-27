package dev.mako.vita.code.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.MdSpan
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CopiedLinkTest {
    @Test
    fun `a copied link is the link and nothing that can't be seen`() {
        val said = "I pushed it, see https://github.com/owner/repo/pull/12 for the rest."
        val selection = SelectionState()
        lateinit var clipboard: Clipboard
        val room = Showroom {
            VitaTheme(dark = true) {
                CompositionLocalProvider(LocalNavigator provides Nowhere, LocalMarkdown provides object : MarkdownHost {}, LocalMenus provides remember { Menus() }, LocalClipboard provides rememberWordsClipboard()) {
                    Box(Modifier.fillMaxSize().padding(20.dp)) {
                        clipboard = LocalClipboard.current
                        SelectionContainer(selection) {
                            val (before, after) = said.split(Link)
                            MarkdownWords(listOf(MdSpan(before), MdSpan(Link, link = Link), MdSpan(after)), Vita.type.body, access = WordsAccess())
                        }
                    }
                }
            }
        }
        selection.selectAll()
        room.millis(100)
        val selected = selection.selectedTexts.single().text
        assertNotEquals("something keeps the mark of the site in its place", said, selected)
        assertEquals(said, selectedWords(selected))
        // As a selection copies.
        room.scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("plain text", selected))) }
        room.millis(300)
        val copied = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java).primaryClip
        assertEquals(said, copied?.getItemAt(0)?.text?.toString())
        room.end()
    }

    private object Nowhere : Navigator {
        override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    private companion object {
        const val Link = "https://github.com/owner/repo/pull/12"
    }
}
