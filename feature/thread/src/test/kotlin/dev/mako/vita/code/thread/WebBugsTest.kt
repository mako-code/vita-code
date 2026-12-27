package dev.mako.vita.code.thread

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.protocol.HTML_RENDER_MIN_HEIGHT
import dev.mako.vita.protocol.HtmlRenderReference
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WebBugsTest {
    @Config(qualifiers = "w411dp-h891dp-420dpi")
    @Test fun `long titles leave room for the visible full screen action`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val title = "Private files · Full workspace on the encrypted drive"
            var opened = false
            stage.over = { PreviewHeader(title, false, true, { error("Tapped title") }, { opened = true }) }
            stage.turn(500)
            stage.shot("preview-toolbar")
            assertEquals(true, stage.places(title).single().right < stage.places("Full screen").single().left)
            stage.tap("Full screen")
            assertEquals(true, opened)
        } finally { stage.end() }
    }

    @Test fun `a report can fold in place or open separately at large text`() {
        val stage = ThreadStage(font = 2f)
        try {
            stage.show(Script.shell(), Script.working().state())
            val title = "Full workspace on the encrypted drive"
            val folded = androidx.compose.runtime.mutableStateOf(false)
            var opens = 0
            stage.over = {
                Column(Modifier.width(288.dp)) {
                    PreviewHeader(title, folded.value, true, { folded.value = !folded.value }, { opens++ })
                }
            }
            stage.turn(500)
            stage.shot("preview-toolbar-large")
            stage.tap(title)
            assertEquals(true, folded.value)
            assertEquals(0, opens)
            stage.tap("Full screen")
            assertEquals(1, opens)
            assertEquals(true, folded.value)
        } finally { stage.end() }
    }

    @Test fun `only bounded page measurements can resize an inline report`() {
        fun height(value: Long) = readOverflow(parseJson("""{"type":"vita-page-overflow","x":false,"y":true,"height":$value}"""))?.height
        assertEquals(280, height(280))
        assertEquals(null, height(-1))
        assertEquals(null, height(Long.MAX_VALUE))
    }

    @Test fun `a short page leaves room for all the words about trying again`() {
        val stage = ThreadStage(font = 2f)
        try {
            stage.show(Script.shell(), Script.working().state())
            val line = PlayedLine(stage.host.connection)
            val page = HtmlRenderReference("att-1", "Drawing", HTML_RENDER_MIN_HEIGHT)
            val words = "Page unavailable. Tap to load it again."
            stage.over = {
                Column(Modifier.width(240.dp).verticalScroll(rememberScrollState())) {
                    HtmlRender(stage.host, page, Modifier)
                    PageNote(words)
                }
            }
            stage.turn(500)
            line.refuse(line.asked("assets.createUrl").single(), "Missing")
            stage.turn(500)
            val notes = stage.places(words).sortedBy { it.top }
            assertEquals(2, notes.size)
            assertEquals(notes.last().height, notes.first().height, 1f)
        } finally {
            stage.end()
        }
    }
}
