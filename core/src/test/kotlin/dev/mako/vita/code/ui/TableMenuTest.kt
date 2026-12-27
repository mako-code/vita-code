package dev.mako.vita.code.ui

import android.app.Application
import android.content.ClipboardManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.parseMarkdown
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a table and a block of code offer when a finger rests on them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TableMenuTest : Navigator {
    private val menus = Menus()
    private val opened = ArrayList<String>()
    private val held = ArrayList<String>()
    private var sheet: (@Composable (close: () -> Unit) -> Unit)? = null
    override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
    override fun back() = Unit
    override fun sheet(content: @Composable (close: () -> Unit) -> Unit) { sheet = content }
    override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit

    private val host = object : MarkdownHost {
        override fun onLink(link: String): Boolean = opened.add(link)
        override fun onLinkLongPress(link: String): Boolean = held.add(link)
    }

    private fun Showroom.at(words: String): Offset = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).first { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { words in it.text } }.boundsInRoot.center

    private fun Showroom.press(at: Offset, millis: Int) {
        val since = SystemClock.uptimeMillis()
        fun send(action: Int) = MotionEvent.obtain(since, SystemClock.uptimeMillis(), action, at.x, at.y, 0).let { (root as View).dispatchTouchEvent(it); it.recycle() }
        send(MotionEvent.ACTION_DOWN); millis(millis); send(MotionEvent.ACTION_UP); millis(400)
    }

    private fun acts() = menus.shown?.menu?.groups.orEmpty().flatten().map { it as Act }
    private fun copied() = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Before fun speak() = RuntimeEnvironment.getApplication().let { Language.start(it, Prefs(File(it.filesDir, "prefs.json"), scope)) }
    @After fun close() = scope.cancel()

    @Test fun `a held table is copied as text or as Markdown, and its words can be selected`() {
        val table = "| Phone | Frames |\n| --- | ---: |\n| Pixel | 120 |\n| [Other](https://example.org/a) | **60** |"
        val blocks = parseMarkdown("$table\n\n```kotlin\nval a = 1\n```")
        val room = Showroom {
            VitaTheme(dark = true) {
                CompositionLocalProvider(LocalNavigator provides this, LocalMarkdown provides host, LocalMenus provides remember { menus }) {
                    SelectionContainer { Column(Modifier.fillMaxSize().padding(20.dp)) { blocks.forEach { MarkdownBlock(it) } } }
                }
            }
        }
        room.press(room.at("Pixel"), 60); assertTrue("a tap does nothing", acts().isEmpty())
        room.press(room.at("Pixel"), 700)
        assertEquals("Table", menus.shown!!.menu.head.title)
        assertEquals(listOf("Copy table", "Copy as Markdown", "Select text"), acts().map { it.name })
        acts()[0].run(); assertEquals("Phone\tFrames\nPixel\t120\nOther\t60", copied())
        acts()[1].run(); assertEquals(table, copied())
        acts()[2].run(); val words = sheet!!; menus.shown = null
        val page = Showroom { VitaTheme(dark = true) { CompositionLocalProvider(LocalNavigator provides this) { Box { words {} } } } }
        assertTrue(page.root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).any { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { "Pixel\t120" in it.text } })
        page.end()

        // A link in a cell answers for itself, and has a menu of its own.
        room.press(room.at("Other"), 60); assertEquals(listOf("https://example.org/a"), opened)
        room.press(room.at("Other"), 700); assertEquals(listOf("https://example.org/a"), held); assertTrue("not both", acts().isEmpty())

        room.press(room.at("val a = 1"), 700)
        assertEquals(listOf("Copy", "Copy as Markdown", "Wrap lines", "Select text"), acts().map { it.name })
        sheet = null; acts().last().run(); assertTrue(sheet != null)
        room.end()
    }
}
