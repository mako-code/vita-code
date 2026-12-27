package dev.mako.vita.code.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.StillWave
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.waveLook
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every set, and every measure at both of its ends, to look at when VITA_PICTURES names a folder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w1240dp-h1860dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WavePictures {
    private fun sheet(name: String, dark: Boolean, columns: Int, all: List<Pair<String, WaveChoice>>, energy: Float = 0.7f) {
        val room = Showroom {
            Stand(dark) {
                Column { all.chunked(columns).forEach { line -> Row { line.forEach { (words, choice) ->
                    Box(Modifier.width((1240 / columns).dp).height(196.dp)) {
                        StillWave(waveLook(RuntimeEnvironment.getApplication(), choice, dark), energy, Modifier.fillMaxSize())
                        Text(words, Vita.type.small, color = Vita.colors.muted)
                    }
                } } } }
            }
        }
        room.shot(name); room.end()
    }

    @Test
    fun pictures() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        val own = listOf(listOf(0xFF0000, 0x0000FF), listOf(0x000000, 0x000000), listOf(0xFFFFFF, 0xFFFFFF, 0xFFFFFF), listOf(0xFFFF00, 0x00FF00, 0xFF00FF, 0x00FFFF))
        val top = WaveChoice.Marks.last
        val ends = listOf(
            "natural" to WaveChoice(), "flat" to WaveChoice(height = 0), "high" to WaveChoice(height = top), "no dust" to WaveChoice(particles = 0), "all dust" to WaveChoice(particles = top),
            "thin" to WaveChoice(ribbon = 0), "wide" to WaveChoice(ribbon = top), "all most" to WaveChoice(height = top, particles = top, ribbon = top, speed = top), "all least" to WaveChoice(height = 0, particles = 0, ribbon = 0, speed = 0),
        ) + own.mapIndexed { index, colors -> "own $index" to WaveChoice(WaveSet.Own, colors) }
        for (dark in listOf(true, false)) {
            val how = if (dark) "dark" else "light"
            sheet("wave-sets-$how", dark, 3, WaveSet.entries.map { it.name to WaveChoice(it) })
            sheet("wave-ends-$how", dark, 3, ends)
            sheet("wave-across-$how", dark, 1, listOf("nobody" to WaveChoice(), "gold" to WaveChoice(WaveSet.Gold)), 0f)
        }
    }
}
