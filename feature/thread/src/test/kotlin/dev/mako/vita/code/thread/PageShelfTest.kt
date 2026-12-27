package dev.mako.vita.code.thread

import android.content.Context
import dev.mako.vita.code.data.LocalRoute
import org.junit.Assert.assertEquals
import org.junit.Test

/** The pages of a conversation run what an agent or an app wrote. A preview's way into the computer's localhost is not theirs. */
class PageShelfTest {
    private class Page : PageSession() {
        val said = ArrayList<String>()
        override val title = "Page"
        override fun wake(context: Context) { said += "wake" }
        override fun sleep() { said += "sleep" }
        override fun stop() { said += "stop" }
    }

    @Test fun `every page of a conversation stops before a preview takes the way into the computer`() {
        val shelf = PageShelf()
        val one = shelf.of("one") { Page() }
        val two = shelf.of("two") { Page() }
        LocalRoute.hold()
        assertEquals("before hold returns, and at once", listOf("stop"), one.said)
        assertEquals(listOf("stop"), two.said)
        LocalRoute.release()
        shelf.close()
        LocalRoute.hold()
        LocalRoute.release()
        assertEquals("a closed conversation is not asked again", listOf("stop", "sleep"), one.said)
    }
}
