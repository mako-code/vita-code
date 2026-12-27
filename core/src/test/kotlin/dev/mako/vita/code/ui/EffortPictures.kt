package dev.mako.vita.code.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.effort.EffortLevel
import dev.mako.vita.code.ui.effort.EffortPanel
import dev.mako.vita.code.ui.effort.rememberEffortState
import dev.mako.vita.code.ui.theme.Vita
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every level of the effort scene in dark and light, to look at when VITA_PICTURES names a folder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w830dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EffortPictures {
    @Test
    fun levels() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        val six = listOf("Low", "Medium", "High", "Extra high", "Max").map { EffortLevel(it, it) } + EffortLevel("on", "Keep going", endless = true)
        var dark by mutableStateOf(true)
        var motion by mutableStateOf(false)
        var corner by mutableStateOf(false)
        var held: dev.mako.vita.code.ui.effort.EffortState? = null
        val room = Showroom {
            Stand(dark) {
                if (corner) return@Stand Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            for (id in listOf("High", "Max", "on")) Box(Modifier.width(386.dp).clip(Shapes.card).background(Vita.colors.raised)) { EffortPanel(rememberEffortState(six, id) {}, "Effort") }
                        }
                    }
                    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 2f)) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            for (id in listOf("Extra high", "on")) Box(Modifier.width(312.dp).clip(Shapes.card).background(Vita.colors.raised)) { EffortPanel(rememberEffortState(six, id) {}, "Effort") }
                            val eight = List(8) { EffortLevel("$it", "Außergewöhnlich gründlich $it") }
                            Box(Modifier.width(312.dp).clip(Shapes.card).background(Vita.colors.raised)) { androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides density) { EffortPanel(rememberEffortState(eight, "5") {}, "Aufwand") } }
                        }
                    }
                }
                if (motion) return@Stand Box(Modifier.padding(start = 14.dp, top = 8.dp).width(386.dp).clip(Shapes.card).background(Vita.colors.raised)) {
                    EffortPanel(rememberEffortState(six, "Medium") {}.also { held = it }, "Effort")
                }
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    for (column in 0..1) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        for (row in 0..3) {
                            val index = row * 2 + column
                            val levels = when (index) { 6 -> listOf(EffortLevel("a", "Standard"), EffortLevel("b", "Extended")); 7 -> listOf(EffortLevel("a", "Automatic")); else -> six }
                            Box(Modifier.width(386.dp).clip(Shapes.card).background(Vita.colors.raised)) {
                                EffortPanel(rememberEffortState(levels, levels.getOrElse(index) { levels.last() }.id) {}, "Effort")
                            }
                        }
                    }
                }
            }
        }
        room.millis(1_500)
        room.shot("effort-dark")
        room.millis(2_300)
        room.shot("effort-dark-later")
        dark = false
        room.millis(500)
        room.shot("effort-light")
        motion = true
        dark = true
        room.millis(1_200)
        val strip = mutableListOf(room.picture())
        fun after(millis: Int) { room.millis(millis); strip += room.picture() }
        val state = held!!
        // A step, then a finger that goes to the end, and back again.
        state.step(1); after(60); after(90); after(150); after(300)
        repeat(14) { state.hold(0.2f + 0.8f * it / 13); room.frames(3); if (it % 2 == 1) strip += room.picture() }
        state.letGo(); after(120); after(300); after(900)
        state.step(-1); after(80); after(120); after(160); after(500)
        val one = strip[0]
        val sheet = android.graphics.Bitmap.createBitmap(one.width / 2 * 4, one.height / 4 * ((strip.size + 3) / 4), android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(sheet)
        strip.forEachIndexed { index, it -> canvas.drawBitmap(it, android.graphics.Rect(0, 0, it.width / 2, it.height / 4), android.graphics.Rect(index % 4 * it.width / 2, index / 4 * it.height / 4, (index % 4 + 1) * it.width / 2, (index / 4 + 1) * it.height / 4), null) }
        java.io.File(System.getenv("VITA_PICTURES")!!, "effort-motion.png").outputStream().use { sheet.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
        corner = true
        room.millis(800)
        room.shot("effort-corners")
        room.end()
    }
}
