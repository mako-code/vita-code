package dev.mako.vita.code.thread

import dev.mako.vita.protocol.ProgressLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArrivedTest {
    @Test fun `only what came after the reader left counts`() {
        assertEquals(0, arrivedSince(listOf("a", "b"), "b"))
        assertEquals(2, arrivedSince(listOf("a", "b", "c", "d"), "b"))
    }

    @Test fun `older messages that load later do not count`() {
        assertEquals(0, arrivedSince(listOf("x", "y", "z", "a", "b"), "b"))
        assertEquals(0, arrivedSince(listOf("a"), null))
    }

    @Test fun `the dock's line takes the short form, or the shorter of the others`() {
        val long = "Reading a private file and running a Python script in the scratch folder"
        assertEquals("Reading a file", brief(ProgressLine(long, "Reading a file"), "Running python"))
        assertEquals("Running python", brief(ProgressLine(long), "Running python"))
        assertEquals("Fixing the tests", brief(ProgressLine("Fixing the tests"), "Run"))
        assertNull(brief(null, null))
    }
}
