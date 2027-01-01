package dev.mako.vita.code

import android.content.Intent
import dev.mako.vita.code.widget.IdeaWidget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h1200dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IdeaWidgetTest {
    @Test fun captureBeforeChoosingAProject() = StandInForge().mac.use { mac ->
        withTestPhone {
            val host = join(mac)
            receive(Intent(IdeaWidget.Action))
            until("new idea") { graph.drafts.onScreen?.startsWith("task:idea-") == true }
            val draft = graph.drafts.open(graph.drafts.onScreen!!)
            type("A quiet reading mode")
            until("saved locally") { draft.string == "A quiet reading mode" }
            assertNull(draft.place)
            receive(Intent(IdeaWidget.Action))
            until("another idea") { graph.drafts.onScreen?.let { it != draft.key && it.startsWith("task:idea-") } == true }
            assertEquals("A quiet reading mode", draft.string)
            val pages = graph.previewReturns
            pages.remember(host, "t", "http://localhost:3000")
            val token = requireNotNull(pages.token(host, "t"))
            pages.remember(host, "t", "http://localhost:3000")
            assertEquals(token, pages.token(host, "t"))
            assertNull(pages.token(host, "other"))
            pages.remember(host, "t", "http://localhost:4000")
            assertNull(pages.resolve(token))
        }
    }
}
