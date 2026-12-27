package dev.mako.vita.code.data

import dev.mako.vita.protocol.RpcException
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingMovesTest {
    private var disk: List<PendingMove>? = null
    private val sent = ArrayList<String>()
    private var answer: suspend (PendingMove) -> Unit = {}
    private var obstacle: String? = null
    private var full = false

    /** Another one over the same disk is the app after a restart. */
    private fun moves(now: Long = 1_000) = PendingMoves(
        CoroutineScope(SupervisorJob() + Dispatchers.Default), { disk }, { if (full) throw IOException("full") else disk = it }, { obstacle },
        { move -> synchronized(sent) { sent += move.id }; answer(move) }, { now },
    )

    private fun move(id: String, thread: String = "t") = PendingMove(ThreadMove("a", thread), "b", "p", "Shop", id, 500)

    @Test
    fun `starts once, however often it is asked`() = runBlocking {
        val moves = moves()
        moves.expect(move("m"))
        answer = { delay(50) }
        assertEquals(1, List(8) { async(Dispatchers.Default) { moves.start("m") } }.awaitAll().count { it })
        assertFalse(moves.start("m"))
        assertFalse("nor after a restart", moves().start("m"))
        assertEquals(listOf("m"), sent)
    }

    @Test
    fun `is off the disk before the machine hears of it`() = runBlocking {
        val moves = moves()
        moves.expect(move("m"))
        answer = { assertEquals(emptyList<PendingMove>(), disk) }
        assertTrue(moves.start("m"))
    }

    @Test
    fun `a lost answer never starts it again, a refusal can be tried again`() = runBlocking {
        val moves = moves()
        moves.expect(move("lost"))
        answer = { throw IOException("gone") }
        assertTrue(runCatching { moves.start("lost") }.exceptionOrNull() is IOException)
        assertFalse(moves().start("lost"))
        moves.expect(move("refused"))
        answer = { throw RpcException("threadHandoff.start", null, "The thread is running a turn.", null) }
        assertTrue(runCatching { moves.start("refused") }.exceptionOrNull() is RpcException)
        answer = {}
        assertTrue(moves().start("refused"))
    }

    @Test
    fun `nothing is sent while something is in the way or it can't be written down`() = runBlocking {
        val moves = moves()
        moves.expect(move("m"))
        obstacle = "A message is waiting."
        assertEquals("A message is waiting.", runCatching { moves.start("m") }.exceptionOrNull()?.message)
        obstacle = null
        full = true
        assertTrue(runCatching { moves.start("m") }.exceptionOrNull() is MoveBlockedException)
        assertEquals(emptyList<String>(), sent)
        full = false
        assertTrue(moves.start("m"))
    }

    @Test
    fun `keeps one for each thread and forgets old ones`() = runBlocking {
        val moves = moves()
        moves.expect(move("first"))
        moves.expect(move("other", "u"))
        moves.expect(move("second"))
        assertEquals(listOf("other", "second"), moves().all.first { it.isNotEmpty() }.map { it.id })
        assertFalse(moves(now = 3 * 24 * 60 * 60 * 1000L).start("second"))
    }
}
