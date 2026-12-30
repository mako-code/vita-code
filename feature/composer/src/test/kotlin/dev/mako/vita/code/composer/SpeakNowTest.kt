package dev.mako.vita.code.composer

import android.app.Application
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** The microphone goes on for the one who touched the tile, once and soon, and for nobody else. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SpeakNowTest {
    /** How often a message box that opens now would listen. */
    private fun opens(during: () -> Unit = {}): Int {
        var begun = 0
        val box = CoroutineScope(Dispatchers.Unconfined)
        box.launch { SpeakNow.follow { begun++ } }
        during()
        box.cancel()
        return begun
    }

    @Test fun `it listens once for each touch`() {
        assertEquals("nobody asked", 0, opens())
        SpeakNow.ask()
        assertEquals(1, opens())
        assertEquals("the next box is somebody else's wish", 0, opens())
        assertEquals("a box that is open already hears it too", 1, opens { SpeakNow.ask() })
    }

    @Test fun `a touch that led nowhere is forgotten`() {
        SpeakNow.ask()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(61))
        assertEquals(0, opens())
    }
}
