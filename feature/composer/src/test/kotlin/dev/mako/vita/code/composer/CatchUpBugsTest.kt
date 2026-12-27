package dev.mako.vita.code.composer

import dev.mako.vita.code.data.ThreadKey
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "w320dp-h568dp-port-420dpi")
internal class CatchUpBugsTest : WritingTest() {
    @Test
    fun `a long change is laid out past its third line`() = with(stage) {
        val about = CatchingUp(smart, ThreadKey(host.id, "t"))
        val detail = "The list keeps its place when a message arrives. ".repeat(8)
        smart.finishes("changes", "Changed: Search | Faster\nChanged: Scrolling | $detail")
        about.open("changes")
        show { CatchUpCard(about, null, true) {} }
        turn(2000)
        assertTrue(lies("Scrolling").height > 3 * lies("Faster").height)
    }
}
