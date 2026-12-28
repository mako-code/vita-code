package dev.mako.vita.code.ui

import android.app.Application
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.MdSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a finger on a text with a link means. The words around the link belong to the text. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LinkTouchTest {
    private val opened = ArrayList<String>()
    private val held = ArrayList<String>()
    private var layout: TextLayoutResult? = null
    private val before = "Words above the link that fill the whole first line of this text and a bit of the next one, then "
    private val after = " and words after it that go on for two more lines, so that there is something below it as well, too."

    private val host = object : MarkdownHost {
        override fun onLink(link: String): Boolean = opened.add(link)
        override fun onLinkLongPress(link: String): Boolean = held.add(link)
    }

    private fun show(selects: Boolean, link: String = "the link") = Showroom {
        VitaTheme(dark = true) {
            CompositionLocalProvider(LocalNavigator provides Nowhere, LocalMarkdown provides host, LocalMenus provides remember { Menus() }) {
                Box(Modifier.fillMaxSize().padding(20.dp)) {
                    val text = @androidx.compose.runtime.Composable { MarkdownWords(listOf(MdSpan(before), MdSpan(link, link = Link), MdSpan(after)), Vita.type.body, access = WordsAccess(onTextLayout = { layout = it })) }
                    if (selects) SelectionContainer { text() } else text()
                }
            }
        }
    }

    @Test
    fun `a paragraph keeps its accessibility node as it grows and a search hit appears`() {
        val content = mutableStateOf("Check")
        val live = mutableStateOf(false)
        val marks = mutableStateOf(emptyList<MdMark>())
        val room = Showroom {
            VitaTheme(dark = true) {
                CompositionLocalProvider(LocalMarkdown provides host) {
                    SelectionContainer {
                        MarkdownWords(listOf(MdSpan(content.value)), Vita.type.body,
                            access = WordsAccess(marks.value, live.value, onTextLayout = { layout = it }))
                    }
                }
            }
        }
        try {
            fun paragraph() = room.root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).single { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == content.value
            }.id
            val start = paragraph()
            live.value = true
            content.value = "Check the latest frame"
            room.millis(64)
            assertEquals(start, paragraph())
            assertEquals(content.value, layout?.layoutInput?.text?.text)
            live.value = false
            marks.value = listOf(MdMark(10, 16, MdMarkKind.FoundActive))
            room.millis(64)
            assertEquals(start, paragraph())
        } finally { room.end() }
    }

    @Test
    fun `only the link itself answers as a link`() = touches(selects = true, listOf(50))

    @Test
    fun `nor does it answer beside itself when a finger rests there`() = touches(selects = false, listOf(50, 700))

    @Test
    fun `words beside a link that goes on in the next line are only words`() {
        val room = show(selects = true, LongLink)
        val view = room.root as View
        val edge = 20 * view.resources.displayMetrics.density
        val result = layout!!
        val first = result.getLineForOffset(before.length + 2)
        val last = result.getLineForOffset(before.length + LongLink.length - 1)
        assertTrue("it goes over several lines", last > first)
        fun tap(at: Int) = result.getBoundingBox(at).center.let { place ->
            val since = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) { MotionEvent.obtain(since, SystemClock.uptimeMillis(), action, place.x + edge, place.y + edge, 0).let { view.dispatchTouchEvent(it); it.recycle() }; room.millis(50) }
            room.millis(500)
        }
        tap(result.getLineStart(first) + 1); assertEquals("before it, in its first line", emptyList<String>(), opened)
        tap(result.getLineEnd(last) - 3); assertEquals("after it, in its last line", emptyList<String>(), opened)
        tap(before.length + 2); assertEquals("the link", listOf(Link), opened)
        room.end()
    }

    private fun touches(selects: Boolean, times: List<Int>) {
        val room = show(selects)
        val view = room.root as View
        val edge = 20 * view.resources.displayMetrics.density
        val result = layout!!
        val box = result.getBoundingBox(before.length + 4)
        val line = result.getLineForOffset(before.length + 4)
        val high = result.getLineBottom(line) - result.getLineTop(line)
        fun press(x: Float, y: Float, millis: Int) {
            val since = SystemClock.uptimeMillis()
            fun send(action: Int) = MotionEvent.obtain(since, SystemClock.uptimeMillis(), action, x + edge, y + edge, 0).let { view.dispatchTouchEvent(it); it.recycle() }
            send(MotionEvent.ACTION_DOWN); room.millis(millis); send(MotionEvent.ACTION_UP); room.millis(700)
        }

        press(box.center.x, box.center.y, 50); assertEquals("touched", listOf(Link), opened); assertEquals(emptyList<String>(), held)
        press(box.center.x, box.center.y, 700); assertEquals("held", listOf(Link), held); assertEquals("and not opened", listOf(Link), opened)
        for (lines in listOf(-0.95f, -0.75f, 0.75f, 0.95f)) for (millis in times) {
            press(box.center.x, box.center.y + high * lines, millis)
            assertEquals("$lines lines away, $millis ms", listOf(Link), opened); assertEquals("$lines lines away, $millis ms", listOf(Link), held)
        }
        room.end()
    }

    private object Nowhere : Navigator {
        override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    private companion object {
        const val Link = "https://example.org/a"
        const val LongLink = "a link so long that it does not fit into what is left of this line"
    }
}
