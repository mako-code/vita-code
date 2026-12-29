package dev.mako.vita.code.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.mako.vita.code.data.BubbleColors
import dev.mako.vita.code.data.BubbleSource
import dev.mako.vita.code.data.BubbleTint
import dev.mako.vita.code.ui.theme.Day
import dev.mako.vita.code.ui.theme.Night
import dev.mako.vita.code.ui.theme.bubbleRgb
import dev.mako.vita.code.ui.theme.paint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BubblePaintTest {
    @Test fun `each side follows the wave independently and fixed colors survive a new wave`() {
        val fixed = BubbleTint(BubbleSource.Custom, 0x8055AA)
        val linked = BubbleTint(BubbleSource.Wave)
        for (colors in listOf(Night, Day)) {
            val neutral = BubbleColors(BubbleTint(), BubbleTint()).paint(colors, colors.mint)
            assertEquals(colors.lifted, neutral.sent)
            assertEquals(colors.raised, neutral.reply)
            val one = BubbleColors(fixed, linked)
            val two = BubbleColors(linked, fixed)
            assertEquals(one.paint(colors, colors.rose).sent, one.paint(colors, colors.mint).sent)
            assertNotEquals(one.paint(colors, colors.rose).reply, one.paint(colors, colors.mint).reply)
            assertNotEquals(two.paint(colors, colors.rose).sent, two.paint(colors, colors.mint).sent)
            assertEquals(two.paint(colors, colors.rose).reply, two.paint(colors, colors.mint).reply)
            assertNotEquals(neutral.reply, two.paint(colors, colors.rose).reply)
            assertNotEquals(neutral.sent, one.paint(colors, colors.rose).sent)
        }
    }

    @Test fun `the ink stays legible at both ends of a sent gradient and across the reply`() {
        fun ratio(a: Color, b: Color): Float {
            val left = a.luminance() + 0.05f
            val right = b.luminance() + 0.05f
            return maxOf(left, right) / minOf(left, right)
        }
        val channel = listOf(0, 64, 128, 192, 255)
        for (colors in listOf(Night, Day)) for (r in channel) for (g in channel) for (b in channel) {
            val rgb = (r shl 16) or (g shl 8) or b
            val custom = BubbleTint(BubbleSource.Custom, rgb)
            val paint = BubbleColors(custom, custom).paint(colors, bubbleRgb(rgb))
            for (surface in listOf(paint.top, paint.bottom, paint.reply)) {
                assertEquals(1f, surface.alpha, 0f)
                assertTrue("contrast on $surface", ratio(colors.ink, surface) >= 4.5f)
            }
        }
    }
}
