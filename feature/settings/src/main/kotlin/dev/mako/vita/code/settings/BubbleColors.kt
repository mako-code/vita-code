package dev.mako.vita.code.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.BubbleSource
import dev.mako.vita.code.data.BubbleTint
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.namedPress
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.bubbleRgb
import dev.mako.vita.code.ui.theme.waveLook

@Composable
internal fun BubbleTint.label(): String = when (source) {
    BubbleSource.Neutral -> stringResource(R.string.settings_bubble_neutral)
    BubbleSource.Wave -> stringResource(R.string.settings_page_wave)
    BubbleSource.Custom -> rgb?.let { "#" + hexOf(it) } ?: stringResource(R.string.settings_bubble_custom)
}

/** The same editor and preview colors in setup and Chat settings. Only one dial opens at a time. */
@Composable
internal fun BubbleColorRows() {
    val prefs = LocalGraph.current.prefs
    val choices by prefs.state(DevicePrefs.bubbleColors)
    val replies by prefs.state(DevicePrefs.chatBubbles)
    var editing by rememberSaveable { mutableStateOf<Spot?>(null) }
    LaunchedEffect(replies) {
        if (!replies && editing == Spot.ReplyColor) editing = null
    }

    @Composable fun picker(spot: Spot, tint: BubbleTint, enabled: Boolean) {
        val open = enabled && editing == spot
        val colors = Vita.colors
        val wave = Vita.wave.colors.body
        val raw = tint.rgb ?: (wave.toArgb() and 0xFFFFFF)
        val swatch = when (tint.source) {
            BubbleSource.Neutral -> colors.muted
            BubbleSource.Wave -> wave
            BubbleSource.Custom -> bubbleRgb(raw)
        }
        val angle by animateFloatAsState(if (open) 180f else 0f, Springs.settle(), label = "bubble choices")
        ValueRow(
            stringResource(spot.title), if (enabled) tint.label() else stringResource(R.string.phone_plain),
            Modifier.spot(spot), enabled = enabled,
            trailing = if (!enabled) null else ({
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(18.dp).drawBehind {
                        drawCircle(swatch)
                        drawCircle(colors.ink.copy(alpha = 0.18f), style = Stroke(1.dp.toPx()))
                    })
                    Icon(Icons.Chevron, Modifier.graphicsLayer { rotationZ = angle }, size = 16.dp, color = colors.muted)
                }
            }),
        ) { editing = if (open) null else spot }
        fun set(choice: BubbleTint) {
            val current = prefs[DevicePrefs.bubbleColors]
            prefs[DevicePrefs.bubbleColors] = if (spot == Spot.SentColor) current.copy(sent = choice) else current.copy(reply = choice)
        }
        Reveal(open) {
            Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                Segments(
                    listOf(stringResource(R.string.settings_bubble_neutral), stringResource(R.string.settings_bubble_wave), stringResource(R.string.settings_bubble_custom)),
                    tint.source.ordinal, Modifier.padding(horizontal = 12.dp),
                ) { index ->
                    val source = BubbleSource.entries[index]
                    set(tint.copy(source = source, rgb = if (source == BubbleSource.Custom) raw else tint.rgb))
                }
                Reveal(tint.source == BubbleSource.Custom) {
                    FixedColors(raw) { set(BubbleTint(BubbleSource.Custom, it)) }
                }
            }
        }
    }

    picker(Spot.SentColor, choices.sent, enabled = true)
    picker(Spot.ReplyColor, choices.reply, enabled = replies)
}

private val Swatches = listOf(WaveSet.Mako, WaveSet.Tide, WaveSet.Orchid, WaveSet.Rose, WaveSet.Ember, WaveSet.Gold)

/** A swatch captures the color once. Unlike Match wave, it stays fixed across light and dark themes. */
@Composable
private fun FixedColors(rgb: Int, onPick: (Int) -> Unit) {
    val context = LocalContext.current
    val shades = remember(context) { Swatches.map { waveLook(context, WaveChoice(it), dark = true).colors.body.toArgb() and 0xFFFFFF } }
    val ring = Vita.colors.ink
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        shades.forEachIndexed { index, color ->
            val selected = color == rgb
            val name = stringResource(Swatches[index].title)
            Box(
                Modifier.size(48.dp).namedPress(name, role = Role.RadioButton, selected = selected) { onPick(color) }
                    .drawBehind {
                        drawCircle(bubbleRgb(color), 16.dp.toPx())
                        if (selected) drawCircle(ring, 20.dp.toPx(), style = Stroke(2.dp.toPx()))
                    },
            )
        }
    }
    Unfolding(stringResource(R.string.settings_bubble_edit), "#" + hexOf(rgb), null) {
        ColorDial(rgb, 0, onPick)
    }
}
