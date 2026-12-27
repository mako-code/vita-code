package dev.mako.vita.protocol

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadHistoryTest {
    private fun item(n: Long, type: String = "command_execution", run: String = "run-1") =
        TurnItem(id = "i$n", type = type, threadId = "t", runId = run, ordinal = n, status = "completed", updatedAt = n)

    private fun row(n: Long, type: String = "command_execution") = item(n, type).let { TimelineRow(visibility = "local", sourceThreadId = "t", sourceItemId = it.id, item = it) }

    private fun page(vararg at: Long, next: String? = null, detached: Boolean = false, turn: Boolean = false) =
        HistoryPage(at.map(::row), emptyList(), emptyList(), next, next != null, turn, detached, false)

    private fun state(vararg at: Long) = ThreadState(rows = at.map(::row), items = at.map(::item), historyCursor = "top", partial = true, topSeam = HistorySeam("i${at[0]}", at[0]))

    private fun ThreadState.order() = rows.map { it.item.ordinal }

    @Test
    fun `an older page goes in front, once`() {
        val next = state(10, 11).withOlder("top", page(7, 8, 10, next = "older"))
        assertEquals(listOf(7L, 8, 10, 11), next.order())
        assertEquals("older", next.historyCursor)
        assertEquals(next, next.withOlder("top", page(1)))
    }

    @Test
    fun `a page far back leaves a gap that later pages close`() {
        val jumped = state(20, 21).withPlaced("top", page(5, 6, next = "c5", detached = true))
        assertEquals(listOf(5L, 6, 20, 21), jumped.order())
        assertEquals(listOf(HistoryGap("i20", 20, 6, "top")), jumped.gaps.map { it.copy(runId = null) })
        assertEquals("c5", jumped.historyCursor)
        val narrower = jumped.withPlaced("top", page(12, 13, next = "c12"))
        assertEquals(12L, narrower.gaps.single().ordinal)
        assertEquals("c12", narrower.gaps.single().cursor)
        val closed = narrower.withPlaced("c12", page(6, 9, next = "c6"))
        assertTrue(closed.gaps.isEmpty())
        assertEquals(listOf(5L, 6, 9, 12, 13, 20, 21), closed.order())
        assertEquals("c5", closed.historyCursor)
    }

    @Test
    fun `deferred work fills in where its row stands`() {
        val anchor = item(3).copy(deferredWork = DeferredWork("w", 4, 6))
        val start = state(1, 3, 8).let { it.copy(rows = it.rows.map { row -> if (row.item.ordinal == 3L) row.copy(item = anchor) else row }, items = listOf(item(1), anchor, item(8))) }
        val half = start.withWork("i3", page(4, 5, next = "w2"))
        assertEquals(listOf(1L, 3, 4, 5, 8), half.order())
        assertEquals("w2", half.rows[1].item.deferredWork?.cursor)
        assertEquals("i3", half.rows[2].workAnchorId)
        val whole = half.withWork("i3", page(6, 7))
        assertEquals(listOf(1L, 3, 4, 5, 6, 8), whole.order())
        assertNull(whole.rows[1].item.deferredWork)
    }

    @Test
    fun `work of a whole turn needs a page of that kind`() {
        val cursor = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"dt\":true}".toByteArray())
        assertTrue(DeferredWork(cursor, 1, 5).needsTurnPage())
        val anchor = item(3).copy(deferredWork = DeferredWork(cursor, 1, 5))
        val start = state(3).copy(rows = listOf(row(3).copy(item = anchor)))
        assertEquals(start, start.withWork("i3", page(4)))
        assertEquals(listOf(3L, 4), start.withWork("i3", page(4, turn = true)).order())
    }

    @Test
    fun `undone runs stay away`() {
        val undone = state(10).copy(runs = listOf(Run(id = "run-1", ordinal = 1, status = "rolled_back", requestedAt = 0)))
        assertEquals(listOf(10L), undone.withOlder("top", page(5)).order())
    }
}
