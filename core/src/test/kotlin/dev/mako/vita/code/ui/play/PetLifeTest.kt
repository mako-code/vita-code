package dev.mako.vita.code.ui.play

import android.os.Looper
import androidx.compose.runtime.BroadcastFrameClock
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** How many frames a pet asks for. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PetLifeTest {
    private val clock = BroadcastFrameClock()
    private val scope = CoroutineScope(Dispatchers.Main + clock)
    private var now = 0L

    /** Lets a screen with [hertz] frames a second run on, and says how many of them the pet drew. */
    private fun PetLife.frames(seconds: Float, hertz: Int = 120): Int {
        val before = frame
        repeat((seconds * hertz).toInt()) {
            now += 1_000_000_000L / hertz
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofNanos(1_000_000_000L / hertz))
            clock.sendFrame(now)
        }
        return frame - before
    }

    private fun lives(still: Boolean = false, pet: Pet? = null, test: PetLife.() -> Unit) {
        val life = PetLife(still, pet)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { life.run() }
        life.test()
        scope.cancel()
    }

    @Test
    fun `touch wakes a sleeper, follows the finger and restarts the delay even when already awake`() = lives(pet = Pet.Soot) {
        change { feel(Feeling.Sleep) }
        frames(7f)
        tap(Look.Young, 0, 0.75f, 0.9f)
        assertEquals(Feeling.Idle, feeling)
        assertEquals(1, contact)
        assertTrue(frames(1f) >= 119)
        frames(1.7f)
        assertEquals(0f, mood.sleep, 0.01f)
        assertTrue(mood.lid > 0.95f && mood.gx * mood.side > 0.6f && mood.gy < 0f)
        tap(Look.Young, 2_700, -0.75f, 0.4f)
        assertEquals(2, contact)
        frames(2.7f)
        assertTrue(mood.gx * mood.side < -0.6f)
        change { stroke(0f, 0.8f) }
        assertEquals(3, contact)
        frames(0.35f)
        assertTrue(mood.rub > 0.65f && mood.comfort < 0.1f)
        change { stroke(0.2f, 0.9f) }
        frames(1.8f)
        assertEquals(3, contact)
        assertTrue(mood.comfort > 0.95f)
        change { leave() }
        assertEquals(4, contact)
        frames(0.3f)
        assertTrue(mood.release > 0.8f)
        frames(3.2f)
        assertEquals(0f, mood.release, 0.01f)
        assertTrue(mood.still)
    }

    @Test
    fun `four quick taps let the third finish and wake no more frames after the act`() = lives(pet = Pet.Soot) {
        frames(3f)
        repeat(4) {
            tap(Look.Young, it * 175L)
            frames(0.175f)
        }
        assertEquals(3, contact)
        frames(0.6f)
        assertTrue(mood[Part.Yarn] > 0.9f && mood[Part.Hug] > 0.9f)
        frames(2.7f)
        assertTrue(mood.still)
        assertEquals(0, frames(0.5f))
    }

    @Test
    fun `without motion a burst draws just the three poses until another touch`() = lives(still = true, pet = Pet.Soot) {
        repeat(4) { tap(Look.Young, it * 175L) }
        assertEquals(3, frame)
        assertTrue(mood[Part.Hug] > 0.9f)
        assertEquals(0, frames(3f))
        change { stroke(-0.2f, 0.6f) }
        assertEquals(0f, mood[Part.Hug], 0f)
    }

    @Test
    fun `asleep it draws nothing`() = lives {
        change { feel(Feeling.Sleep) }
        assertTrue("it lies down", frames(8f) > 60)
        assertEquals(0, frames(60f))
        change { feel(Feeling.Ask) }
        assertTrue("and wakes at once", frames(0.5f) > 10)
    }

    @Test
    fun `at work it draws on every display frame up to 120 Hz`() = lives {
        change { feel(Feeling.Work) }
        for (hertz in listOf(60, 90, 120)) assertEquals(2 * hertz, frames(2f, hertz))
    }

    @Test
    fun `a walk draws on every display frame, and nothing once it is over`() = lives {
        change { feel(Feeling.Sleep) }
        frames(8f)
        var left = 4f
        begin(object : Goes { override fun step(seconds: Float): Boolean { left -= seconds; return left > 0f } })
        for (hertz in listOf(60, 120)) assertEquals(hertz, frames(1f, hertz))
        frames(4f)
        assertEquals(0, frames(20f))
    }

    @Test
    fun `at rest most of the frames are left out`() = lives {
        frames(4f)
        val share = frames(60f) / (60f * 120f)
        assertTrue("$share", share in 0.02f..0.75f)
    }

    @Test
    fun `without animations there is one picture for each change`() = lives(still = true) {
        change { feel(Feeling.Work) }
        assertEquals(1, frame)
        assertEquals(0, frames(3f))
    }
}
