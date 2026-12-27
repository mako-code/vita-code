package dev.mako.vita.code.thread

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import dev.mako.vita.protocol.HtmlRenderReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A page whose address is still on its way when it is scrolled past. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
class LatePageTest {
    @Test
    fun `it does not start out of sight, and starts once it is seen again`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val line = PlayedLine(stage.host.connection)
            val shelf = PageShelf()
            val page = HtmlSession(stage.host, HtmlRenderReference("att-1", "Counter", 200))
            fun asked() = line.asked("assets.createUrl")
            val address = json("""{"relativeUrl":"/api/assets/att-1","expiresAt":${System.currentTimeMillis() + 3_600_000}}""")
            stage.over = { PageSlot(page, shelf, Modifier.fillMaxSize()) }
            stage.turn(100)
            page.wake(RuntimeEnvironment.getApplication())
            stage.turn(200)
            assertEquals(1, asked().size)
            stage.over = null
            stage.turn(200)
            line.answer(asked()[0], address)
            stage.turn(400)
            assertNull("nothing runs out of sight", page.view)

            stage.over = { PageSlot(page, shelf, Modifier.fillMaxSize()) }
            stage.turn(300)
            asked().getOrNull(1)?.let { line.answer(it, address) }
            stage.turn(400)
            assertNotNull("it is there once it is seen", page.view)
            shelf.close()
        } finally {
            stage.end()
        }
    }
}
