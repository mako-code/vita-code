package dev.mako.vita.code.ui.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveVisibilityTest {
    @Test fun `opening, completing and reversing Back never show two waves`() {
        for (frame in (0..100) + (100 downTo 78) + (78..100) + (100 downTo 0)) {
            val progress = frame / 100f
            val chat = waveVisibility(progress, 0f)
            val home = waveVisibility(1f, progress)
            assertTrue(chat in 0f..1f && home in 0f..1f)
            assertEquals(0f, chat * home, 0f)
        }
        assertEquals(1f, waveVisibility(1f, 0f), 0f)
        assertEquals(0f, waveVisibility(1f, 1f), 0f)
    }
}
