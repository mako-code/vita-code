package dev.mako.vita.code.ui

import androidx.compose.ui.unit.IntRect
import dev.mako.vita.code.ui.motion.waveRegions
import org.junit.Assert.assertEquals
import org.junit.Test

class WaveRegionsTest {
    @Test fun `a small composer sign no longer reserves a screen of pixels below the header`() {
        val sign = IntRect(82, 1848, 151, 1898)
        val header = IntRect(-3, -7, 1083, 174)
        assertEquals(listOf(IntRect(0, 0, 1080, 174), sign), waveRegions(listOf(sign, header), 1080, 2340))
    }

    @Test fun `a reflection can bridge an apparent gap and small savings never add a layer`() {
        val header = IntRect(20, 200, 1100, 300)
        val sign = IntRect(20, 1600, 90, 1640)
        val bridge = IntRect(20, 296, 500, 1400)
        val inner = IntRect(50, 315, 120, 330)
        assertEquals(listOf(IntRect(20, 200, 1080, 1640)), waveRegions(listOf(bridge, inner, sign, header), 1080, 2340))
        assertEquals(listOf(IntRect(20, 200, 180, 1640)), waveRegions(listOf(header, sign), 180, 2340))
        assertEquals(emptyList<IntRect>(), waveRegions(listOf(header, sign), 1080, 200))
    }

    @Test fun `the largest empty band separates two groups at an offset within the window`() {
        val bounds = listOf(
            IntRect(50, 120, 1010, 280), IntRect(60, 335, 500, 420),
            IntRect(100, 1775, 200, 1850), IntRect(250, 1880, 800, 2001),
        )
        assertEquals(
            listOf(IntRect(50, 120, 1010, 420), IntRect(100, 1775, 800, 1950)),
            waveRegions(bounds.reversed(), 1080, 1950),
        )
    }
}
