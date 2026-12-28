package dev.mako.vita.code.ui

import android.os.Looper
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
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h300dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KitFiguresTest {
    @Test
    fun `a running time stops waking every second once it shows only minutes`() {
        var time = 3_599_000L
        var reads = 0
        val room = Showroom { Stand(true) { Ticking(since = 0) { reads++; time } } }
        try {
            val looper = shadowOf(Looper.getMainLooper())
            val before = reads
            time = 3_600_000L
            looper.idleFor(Duration.ofSeconds(2))
            room.frames()
            assertEquals("the change of hour", before + 1, reads)
            time = 3_660_000L
            looper.idleFor(Duration.ofSeconds(59))
            room.frames()
            assertEquals("the next minute", before + 2, reads)
        } finally {
            room.end()
        }
    }

    @Test
    fun `figures roll inside their own line, and an evening begins at six`() {
        var time by mutableStateOf("4:30")
        var high = 0
        val room = Showroom { Stand(true) { Box(Modifier.padding(start = 40.dp, top = 100.dp)) { Figures(time, Vita.type.figure, Modifier.onSizeChanged { high = it.height }) } } }
        val top = 200
        val still = room.points()
        val ground = still[0, 0]
        fun Points.inked(from: Int, to: Int) = (from * width until to * width).any { all[it] != ground }
        assertTrue(still.inked(top, top + high))
        time = "5:45"
        var moved = 0
        repeat(60) {
            room.frames()
            val now = room.points()
            assertTrue("above the line in frame $it", !now.inked(0, top))
            assertTrue("below the line in frame $it", !now.inked(top + high, now.height))
            if (it == 6) room.shot("kit-figures-rolling")
            if (!now.all.contentEquals(still.all)) moved++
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
