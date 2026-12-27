package dev.mako.vita.code.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectSearchBugsTest {
    @Test fun `a search can still be cleared when a computer goes offline`() {
        assertTrue(showProjectSearch(12, ""))
        assertTrue(showProjectSearch(11, "missing"))
        assertFalse(showProjectSearch(11, ""))
    }
}
