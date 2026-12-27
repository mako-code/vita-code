package dev.mako.vita.code.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.Wave
import dev.mako.vita.code.ui.motion.waveEnergy
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.waveLook
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Everything the strands draw, side by side, to look at when VITA_PICTURES names a folder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h260dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StrandPictures {
    @Before fun wanted() = assumeTrue(System.getenv("VITA_PICTURES") != null)

    private fun sheet(name: String, shots: List<Bitmap>, columns: Int, scale: Float = 0.66f) {
        val one = shots[0]
        val wide = (one.width * scale).toInt()
        val tall = (one.height * scale).toInt()
        val sheet = Bitmap.createBitmap(wide * columns, tall * ((shots.size + columns - 1) / columns), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        shots.forEachIndexed { index, it -> canvas.drawBitmap(it, null, Rect(index % columns * wide, index / columns * tall, (index % columns + 1) * wide, (index / columns + 1) * tall), paint) }
        File(System.getenv("VITA_PICTURES")!!).mkdirs()
        File(System.getenv("VITA_PICTURES")!!, "$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private class State(val works: Int, val waits: Boolean = false, val finger: Float? = null, val rtl: Boolean = false)

    @Test
    fun wave() {
        var now by mutableStateOf(State(0))
        var dark by mutableStateOf(true)
        val hero = Hero()
        val room = Showroom {
            Stand(dark) {
                CompositionLocalProvider(LocalHero provides hero, LocalLayoutDirection provides if (now.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Wave(Vita.wave, waveEnergy(now.works), Modifier.fillMaxWidth().height(205.dp), waits = now.waits, waitsAt = wavePlace(0, 3))
                    val words = if (now.finger != null) "Terminal colors" else if (now.waits) "Release build\nwaits for you" else if (now.works == 0) "All quiet" else "${now.works} agents working"
                    Box(Modifier.padding(start = 24.dp, top = 131.dp)) { Text(words, Vita.type.headline) }
                }
            }
        }
        for (night in listOf(true, false)) {
            dark = night
            val shots = listOf(State(0), State(1), State(3), State(6), State(2, waits = true), State(3, finger = 0.62f), State(0, waits = true), State(3, rtl = true)).map {
                now = it
                hero.touch.at = it.finger ?: 0.5f
                hero.touch.held = it.finger != null
                room.millis(4_200)
                room.picture()
            }
            sheet(if (night) "wave-dark" else "wave-light", shots, 2)
            if (night) sheet("wave-close", listOf(shots[2]), 1, 1f)
        }
        room.end()
    }

    /** Nobody works: five seconds, one picture each, beside three agents. */
    @Test
    fun rest() {
        var works by mutableStateOf(0)
        val room = Showroom {
            Stand(true) {
                Wave(Vita.wave, waveEnergy(works), Modifier.fillMaxWidth().height(205.dp))
                Box(Modifier.padding(start = 24.dp, top = 131.dp)) { Text(if (works == 0) "One open issue" else "3 agents working", Vita.type.headline) }
            }
        }
        val shots = MutableList(5) { if (it > 0) room.millis(1_000); room.picture() }
        works = 3
        room.millis(2_500)
        shots += room.picture()
        sheet("wave-rest", shots, 2, 0.5f)
        room.end()
    }

    /** Every set of colors at work, and waiting. */
    @Test
    fun sets() {
        var set by mutableStateOf(WaveSet.Mako)
        var waiting by mutableStateOf(false)
        var dark by mutableStateOf(true)
        val room = Showroom {
            Stand(dark) {
                val look = waveLook(LocalContext.current, WaveChoice(set), dark)
                Wave(look, waveEnergy(3), Modifier.fillMaxWidth().height(205.dp), waits = waiting)
                Box(Modifier.padding(start = 24.dp, top = 160.dp)) { Text(set.name, Vita.type.headline) }
            }
        }
        for (night in listOf(true, false)) {
            dark = night
            sheet(if (night) "sets-dark" else "sets-light", WaveSet.entries.flatMap { one -> listOf(false, true).map { set = one; waiting = it; room.millis(1_300); room.picture() } }, 8, 0.33f)
        }
        room.end()
    }

    /** As low as a line of text, where it is a voice, and as a tile. */
    @Test
    fun small() {
        var dark by mutableStateOf(true)
        val room = Showroom {
            Stand(dark) {
                Box(Modifier.padding(horizontal = 60.dp, vertical = 20.dp).fillMaxWidth().height(36.dp)) { Wave(Vita.wave, 1f, Modifier.fillMaxSize()) }
                Box(Modifier.padding(start = 60.dp, top = 80.dp).fillMaxWidth(0.34f).height(58.dp)) { Wave(Vita.wave, 0.8f, Modifier.fillMaxSize()) }
                Box(Modifier.padding(start = 220.dp, top = 80.dp).fillMaxWidth(0.8f).height(84.dp)) { Wave(Vita.wave, 0.8f, Modifier.fillMaxSize()) }
            }
        }
        val shots = List(4) { dark = it < 2; room.millis(1_700); room.picture() }
        sheet("wave-small", shots, 2)
        room.end()
    }
}
