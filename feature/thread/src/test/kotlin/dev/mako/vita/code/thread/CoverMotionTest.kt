package dev.mako.vita.code.thread

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CoverMotionTest {
    @Test fun `a missing frame cannot keep the viewer hidden or prevent dismissal`() = runTest {
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(coroutineContext + clock)
        var closed = 0
        val motion = CoverMotion(scope) { closed++ }
        scope.launch { motion.enter() }
        runCurrent()
        assertTrue(clock.hasAwaiters)
        advanceUntilIdle()
        assertEquals(1f, motion.value)
        motion.leave()
        runCurrent()
        assertTrue(clock.hasAwaiters)
        advanceUntilIdle()
        assertEquals(1, closed)
    }

    @Test fun `a second Back during opening closes the viewer once without another frame`() = runTest {
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(coroutineContext + clock)
        var closed = 0
        val motion = CoverMotion(scope) { closed++ }
        scope.launch { motion.enter() }
        runCurrent()
        motion.leave()
        runCurrent()
        motion.leave()
        assertEquals(1, closed)
        advanceUntilIdle()
        assertEquals(1, closed)
    }
}
