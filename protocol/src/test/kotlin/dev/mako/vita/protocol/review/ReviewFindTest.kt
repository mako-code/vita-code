package dev.mako.vita.protocol.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Words in the lines of files, and lines taken along as code. */
class ReviewFindTest {
    private fun file(path: String, vararg lines: String) = sourceFile(path, lines.joinToString("\n"))
    private val one = file("a.kt", "val total = 1", "", "Total(total)")
    private val none = file("b.kt", "nothing")
    private val two = file("c.kt", "a", "sub\ttotal", "b")

    @Test
    fun `every hit is counted and known by its place`() {
        val found = findLines(listOf(one, none, two), "total")
        assertEquals(4, found.total)
        assertEquals(listOf("a.kt 0 4", "a.kt 2 0", "a.kt 2 6", "c.kt 1 4"), (0 until 4).map { index -> found.at(index)!!.let { "${it.found.file.path} ${it.line} ${it.found.start(it.hit)}" } })
        assertNull(found.at(4))
        assertNull(found.at(-1))
        assertEquals("both in the last line", 1..2, found.of(one)!!.on(2))
        assertTrue(found.of(one)!!.on(1).isEmpty())
        assertEquals("nothing above what is read", 1, found.next(0, 1))
        assertEquals("in the file after it", 3, found.next(1, 0))
        assertEquals("round to the first", 0, found.next(2, 2))
        assertEquals(0, findLines(emptyList(), "total").total)
    }

    @Test
    fun `a file that arrives moves nobody off their hit`() {
        val found = findLines(listOf(one, two), "total")
        val here = found.at(3)!!
        val more = findLines(listOf(file("0.kt", "total", "total"), one, two), "total", found)
        assertSame("known already", found.of(two), more.of(two))
        assertEquals(5, more.follow(here))
        val changed = findLines(listOf(one, file("c.kt", "x", "y", "total", "total")), "total", found)
        assertEquals("the next one in what the file is now", 3, changed.follow(here))
        assertEquals("other words are looked for anew", 1, findLines(listOf(one), "val", found).total)
    }

    @Test
    fun `a search nobody waits for ends in the middle of a file`() {
        var looks = 0
        val long = sourceFile("long.txt", "x\n".repeat(100_000))
        assertThrows(IllegalStateException::class.java) { findLines(listOf(long), "x") { check(looks++ < 3) } }
        assertEquals(4, looks)
    }
}
