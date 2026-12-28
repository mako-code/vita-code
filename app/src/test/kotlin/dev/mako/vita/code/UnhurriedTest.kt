package dev.mako.vita.code

import android.app.Application
import android.os.Looper
import dev.mako.vita.code.watch.unhurried
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** On the main thread of Robolectric, whose clock goes on only when it is told to. So no machine is too slow for it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UnhurriedTest {
    @Test
    fun `the first comes at once, a crowd is told of seldom, and the last is never left out`() {
        val main = shadowOf(Looper.getMainLooper())
        val scope = CoroutineScope(Dispatchers.Main)
        // Unlike a state it keeps everything for a slow reader, so what is left out was left out by [unhurried].
        val from = MutableSharedFlow<Int>(extraBufferCapacity = 64)
        val seen = ArrayList<Int>()
        fun comes(value: Int) { assertTrue(from.tryEmit(value)); main.idle() }
        fun passes(ms: Long) = main.idleFor(Duration.ofMillis(ms))
        try {
            scope.launch { from.unhurried(300).collect { seen += it } }
            main.idle()
            comes(0)
            assertEquals("the first at once", listOf(0), seen)

            // One every 10 ms, until 450 ms after the first.
            for (value in 1..45) { comes(value); passes(10) }
            assertEquals("a crowd once in a pause, and then its latest", listOf(0, 30), seen)
            passes(149)
            assertEquals("not before the pause is over", listOf(0, 30), seen)
            passes(1)
            assertEquals("the last is told of", listOf(0, 30, 45), seen)

            passes(700)
            assertEquals("nothing comes, nothing is told", listOf(0, 30, 45), seen)
            comes(99)
            assertEquals("after a rest at once again", listOf(0, 30, 45, 99), seen)
        } finally {
            scope.cancel()
            main.idle()
        }
    }
}
