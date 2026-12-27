package dev.mako.vita.code

import dev.mako.vita.code.watch.unhurried
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnhurriedTest {
    @Test
    fun `the first comes at once, a crowd is told of seldom, and the last is never left out`() = runBlocking {
        val from = MutableStateFlow(0)
        val seen = CopyOnWriteArrayList<Int>()
        val listening = launch { from.unhurried(300).collect { seen += it } }
        delay(50)
        assertEquals(listOf(0), seen.toList())
        repeat(60) { from.value++; delay(10) }
        assertTrue("$seen", seen.size in 2..4)
        delay(700)
        assertEquals(60, seen.last())
        from.value = 99
        delay(50)
        assertEquals("after a rest at once again", 99, seen.last())
        listening.cancel()
    }
}
