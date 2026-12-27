package dev.mako.vita.code

import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.PaneWidths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaneWidthsTest {
    private fun panes(window: Int, side: Boolean = false, hinge: Int? = null) = PaneWidths(window.dp, hinge?.dp, side, listWanted = true)

    @Test
    fun `a conversation keeps its width whatever opens beside it`() {
        for (window in 820..1600) for (share in listOf(0f, 0.45f, 1f)) {
            val panes = panes(window, side = true)
            assertTrue("$window", panes.sideOpen)
            assertTrue("$window at $share: ${panes.main(share)}", panes.main(share) >= 359.9.dp)
            assertTrue("$window at $share: ${panes.side(share)}", panes.side(share) >= 319.9.dp)
        }
        for (window in 700..1600) assertTrue("$window: ${panes(window).main(0.45f)}", panes(window).main(0.45f) >= 359.9.dp)
    }

    @Test
    fun `a companion pushes the list away before the conversation gets narrow`() {
        assertTrue(panes(1000).listFits)
        assertFalse(panes(1000, side = true).listFits)
        assertTrue(panes(1280, side = true).listFits)
    }

    @Test
    fun `an unfolded phone keeps both, with the list as narrow as it can be`() {
        val panes = panes(673)
        assertTrue(panes.listFits)
        assertEquals(240.dp, panes.list)
        assertEquals(333.dp, panes.main(0.45f))
    }

    @Test
    fun `a hinge divides the window only where the conversation fits beyond it`() {
        assertEquals(262.dp, panes(800, hinge = 350).list)
        assertEquals("360 beyond it, but 12 of them are the gap", 300.dp, panes(760, hinge = 400).list)
    }
}
