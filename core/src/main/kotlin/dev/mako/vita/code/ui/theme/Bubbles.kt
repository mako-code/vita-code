package dev.mako.vita.code.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import dev.mako.vita.code.data.BubbleColors
import dev.mako.vita.code.data.BubbleSource
import dev.mako.vita.code.data.BubbleTint
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Prefs

/** One palette for the whole conversation, including every block of a long reply and the Settings preview. */
@Immutable
class BubblePaint internal constructor(val sent: Color, val reply: Color, colors: VitaColors) {
    internal val top = lerp(sent, colors.ink, 0.035f)
    internal val bottom = lerp(sent, colors.raised, 0.25f)
    val sentBrush = Brush.verticalGradient(listOf(top, bottom))
}

fun bubbleRgb(rgb: Int): Color = Color(rgb or (0xFF shl 24))

internal fun BubbleColors.paint(colors: VitaColors, wave: Color): BubblePaint {
    // Limit the tint over a theme surface so even white on a dark theme, or black on light,
    // keeps the original text, links and inline controls readable.
    fun BubbleTint.fill(surface: Color, opacity: Float): Color {
        val tone = when (source) {
            BubbleSource.Neutral -> return surface
            BubbleSource.Wave -> wave
            BubbleSource.Custom -> rgb?.let { bubbleRgb(it) } ?: return surface
        }
        return tone.copy(alpha = opacity).compositeOver(surface)
    }
    return BubblePaint(sent.fill(colors.lifted, 0.26f), reply.fill(colors.raised, if (colors.dark) 0.14f else 0.12f), colors)
}

@Composable
fun rememberBubblePaint(prefs: Prefs): BubblePaint {
    val choices by prefs.state(DevicePrefs.bubbleColors)
    val colors = Vita.colors
    val wave = Vita.wave.colors
    return remember(colors, wave, choices) { choices.paint(colors, wave.body) }
}
