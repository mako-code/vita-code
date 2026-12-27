package dev.mako.vita.code.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SafeFilesTest {
    @Test
    fun `a name shows all that is in it`() {
        assertEquals("Update_kpa.x", fileName("Update\u202Ekpa.x"))
        assertEquals("a_b.txt", fileName("a\u200Bb.txt"))
        assertEquals("Größe 図.pdf", fileName("Größe 図.pdf"))
    }
}
