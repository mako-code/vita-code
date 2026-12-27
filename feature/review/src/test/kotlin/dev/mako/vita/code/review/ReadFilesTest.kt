package dev.mako.vita.code.review

import dev.mako.vita.protocol.review.ChangePrint
import org.junit.Assert.assertEquals
import org.junit.Test

/** How much of what was ticked off stays on the phone. */
class ReadFilesTest {
    private val day = 24 * 60 * 60_000L
    private fun ticks(thread: String, at: Long, files: Int) = ReadThere("mac", thread, "git:working-tree", at, (1..files).associate { "src/$it.kt" to ChangePrint("p") })
    private fun kept(vararg all: ReadThere, now: Long = 100 * day) = ReadFiles.bounded(all.toList(), now).map { it.threadId }

    @Test
    fun `what is old or too much goes, the oldest first`() {
        assertEquals(listOf("new", "week"), kept(ticks("week", 93 * day, 3), ticks("new", 99 * day, 3), ticks("spring", 10 * day, 3)))
        assertEquals("no more than fit", listOf("c", "b"), kept(ticks("a", 97 * day, 10), ticks("b", 98 * day, ReadFiles.Most / 2), ticks("c", 99 * day, ReadFiles.Most / 2)))
        assertEquals("but never the one somebody is at", listOf("a"), kept(ticks("a", 99 * day, ReadFiles.Most + 1), ticks("b", 98 * day, 1)))
    }
}
