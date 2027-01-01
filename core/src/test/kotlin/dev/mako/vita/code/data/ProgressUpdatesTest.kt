package dev.mako.vita.code.data

import dev.mako.vita.protocol.ProgressLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ProgressUpdatesTest {
    @Test
    fun `the progress card keeps six distinct lines and shows none of them to the next run`() {
        var updates = ProgressUpdates("first", ProgressLine("Read"))
        for (text in listOf("Plan", "Build", "Test", "Write", "Check", "Fix", "Check")) updates = updates.next(ProgressLine(text))
        updates = updates.next(ProgressLine("Check", "Tests"))
        assertEquals("Check", updates.line.current)
        assertEquals(listOf("Fix", "Write", "Test", "Build", "Plan"), updates.earlier)
        assertSame(updates, updates.forRun("first"))
        assertNull(updates.forRun("second"))
        assertNull("a finished chat has no active turn", updates.forRun(null))
    }
}
