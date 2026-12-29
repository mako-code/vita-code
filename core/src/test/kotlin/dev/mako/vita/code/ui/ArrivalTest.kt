package dev.mako.vita.code.ui

import dev.mako.vita.code.ui.motion.Arrival
import dev.mako.vita.code.ui.motion.Opening
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArrivalTest {
    @Test
    fun `only the initial rows share the opening and cancellation releases just their own hold`() {
        val opening = Opening()
        val first = Arrival(opening)
        val second = Arrival(opening)
        opening.built = true
        val delayed = Arrival(opening)
        first.leave()
        first.leave()
        assertTrue(opening.preparingRows)
        second.leave()
        assertFalse(opening.preparingRows)
        delayed.leave()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a history page arriving after the screen is built does not hold the opening edge`() = runTest {
        val opening = Opening().apply { built = true }
        val rows = Arrival(opening)

        // The composer is ready. Don't spend another timeout waiting for the list.
        opening.wait { true }
        assertEquals(0L, testScheduler.currentTime)
        rows.leave()
    }
}
