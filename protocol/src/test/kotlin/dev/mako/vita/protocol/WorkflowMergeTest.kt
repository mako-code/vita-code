package dev.mako.vita.protocol

import dev.mako.vita.protocol.WorkflowSide.Computer
import dev.mako.vita.protocol.WorkflowSide.Phone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowMergeTest {
    @Test fun `separate edits near the same gap preserve line endings and do not duplicate shared changes`() {
        val base = "start\r\nold\r\nkeep\r\nlast\r\n"
        val phone = "start\r\nadded\r\nold\r\nkeep\r\nend\r\n"
        val other = "start\r\nnew\r\nkeep\r\nend\r\n"
        val expected = "start\r\nadded\r\nnew\r\nkeep\r\nend\r\n"
        assertEquals(expected, workflowMerge(base, phone, other).resolve())
        assertEquals(expected, workflowMerge(base, other, phone).resolve())
        assertEquals("A\nb", workflowMerge("a\nb\n", "A\nb\n", "a\nb").resolve())
        assertEquals("A\nB", workflowMerge("a\nb", "a\nB", "A\nb").resolve())
        assertEquals("b\nc\nd", workflowMerge("a\nb\nc", "b\nc", "a\nb\nc\nd").resolve())
    }

    @Test fun `every overlap needs a choice and both sets of unrelated edits are retained`() {
        val result = workflowMerge("a\nb\nc\nd\ne\nf\ng", "A\nb\nC\nd\nE\nf\ng", "a\nb\nthird\nd\nfifth\nf\nG")
        assertEquals(listOf(3, 5), result.overlaps.map { it.firstLine })
        assertEquals(setOf("c", "C", "third", "e", "E", "fifth"), result.highlighted.map { it.text }.toSet())
        assertNull(result.resolve())
        assertNull(result.resolve(mapOf(0 to Phone, 7 to Computer)))
        assertEquals("A\nb\nC\nd\nfifth\nf\nG", result.resolve(mapOf(0 to Phone, 1 to Computer)))
        assertEquals("A\nb\nthird\nd\nE\nf\nG", result.resolve(mapOf(1 to Phone, 0 to Computer)))
    }

    @Test fun `same gap insertions agree exactly or need a choice`() {
        val mine = "a\nfirst\nb"
        val theirs = "a\nsecond\nb"
        assertEquals(mine, workflowMerge("a\nb", mine, mine).resolve())
        val result = workflowMerge("a\nb", mine, theirs)
        val conflict = result.overlaps.single()
        assertEquals(2, conflict.firstLine)
        assertEquals(1, conflict.lastLine)
        assertNull(result.resolve())
        assertEquals(mine, result.resolve(mapOf(0 to Phone)))
        assertEquals(theirs, result.resolve(mapOf(0 to Computer)))
        assertNull(workflowMerge("", "one", "two").resolve())
    }

    @Test fun `an edit spanning multiple changes or an insertion inside a deletion is one complete choice`() {
        val base = "a\nb\nc\nd\ne"
        val mine = "a\ne"
        val theirs = "a\nB\nc\nD\ne"
        val result = workflowMerge(base, mine, theirs)
        val conflict = result.overlaps.single()
        assertEquals(2, conflict.firstLine)
        assertEquals(4, conflict.lastLine)
        assertTrue(conflict.phone.isEmpty())
        assertEquals(listOf("B", "c", "D"), conflict.computer)
        assertEquals(mine, result.resolve(mapOf(0 to Phone)))
        assertEquals(theirs, result.resolve(mapOf(0 to Computer)))
        assertNull(workflowMerge(base, mine, "a\nb\nx\nc\nd\ne").resolve())
    }

    @Test fun `one changed side always round trips repeated lines, empty files, whitespace and large rewrites`() {
        val samples = listOf("", "\n", "a", "a\n", "a\r\n", " \n\t", "a\na\nb\nb", "b\na\na\nb", "x\n".repeat(900))
        for (original in samples) for (value in samples) {
            assertEquals(value, workflowMerge(original, value, original).resolve())
            assertEquals(value, workflowMerge(original, original, value).resolve())
            assertEquals(value, workflowMerge(original, value, value).resolve())
        }
        assertNull(workflowMerge(samples.last(), "a\n".repeat(900), "b\n".repeat(900)).resolve())
    }
}
