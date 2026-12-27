package dev.mako.vita.code.thread

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.lights
import dev.mako.vita.code.ui.motion.rememberLoop
import dev.mako.vita.code.ui.motion.rememberStill
import dev.mako.vita.code.ui.strand.light
import dev.mako.vita.code.ui.theme.Vita

/** Whether the phone is set to do without animations. */
/** Light in the app's two colors that moves through the words of the running step. Drawn only, so nothing is laid out again. With the one color they lie [on] it goes on while the page stands still. */
@Composable
internal fun Modifier.shimmer(active: Boolean, on: Color? = null): Modifier {
    if (!active || rememberStill() || !LocalOnTop.current) return this
    val shine = Vita.light
    val loop = rememberLoop(2_200)
    val light = remember(shine) { listOf(shine.start.copy(alpha = 0f), shine.start, shine.end, shine.end.copy(alpha = 0f)) }
    return lights(on, mark = { loop.value.toBits() }) {
        val center = size.width * (loop.value * 2f - 0.4f)
        val reach = 84.dp.toPx()
        drawRect(Brush.linearGradient(light, Offset(center - reach, 0f), Offset(center + reach, 0f)), blendMode = BlendMode.SrcAtop)
    }
}
