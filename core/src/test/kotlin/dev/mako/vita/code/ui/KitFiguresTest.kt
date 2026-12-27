package dev.mako.vita.code.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.kit.ClockWords
import dev.mako.vita.code.ui.kit.Figures
import dev.mako.vita.code.ui.kit.dayWords
import dev.mako.vita.code.ui.theme.Vita
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h300dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KitFiguresTest {
    @Test
    fun `figures roll inside their own line, and an evening begins at six`() {
        var time by mutableStateOf("4:30")
        var high = 0
        val room = Showroom { Stand(true) { Box(Modifier.padding(start = 40.dp, top = 100.dp)) { Figures(time, Vita.type.figure, Modifier.onSizeChanged { high = it.height }) } } }
        val top = 200
        val ground = room.picture().getPixel(0, 0)
        fun inked(from: Int, to: Int): Boolean {
            val picture = room.picture()
            val pixels = IntArray(picture.width * (to - from))
            picture.getPixels(pixels, 0, picture.width, 0, from, picture.width, to - from)
            return pixels.any { it != ground }
        }
        assertTrue(inked(top, top + high))
        val still = room.picture()
        time = "5:45"
        var moved = 0
        repeat(60) {
            room.frames()
            assertTrue("above the line in frame $it", !inked(0, top))
            assertTrue("below the line in frame $it", !inked(top + high, room.picture().height))
            if (it == 6) room.shot("kit-figures-rolling")
            if (!room.picture().sameAs(still)) moved++
        }
        assertTrue("it did roll", moved > 20)
        room.end()

        val words = ClockWords(RuntimeEnvironment.getApplication(), Locale.US)
        val today = LocalDate.of(2026, 12, 22)
        fun at(hour: Int, minute: Int) = dayWords(today.atTime(hour, minute).atZone(ZoneId.of("Europe/Berlin")), today, words)
        assertEquals("Today", at(16, 45))
        assertEquals("Today", at(17, 59))
        assertEquals("Tonight", at(18, 0))
    }
}
