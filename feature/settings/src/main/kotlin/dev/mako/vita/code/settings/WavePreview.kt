package dev.mako.vita.code.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Hero
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalHero
import dev.mako.vita.code.ui.Squircle
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.motion.Wave
import dev.mako.vita.code.ui.motion.rememberStill
import dev.mako.vita.code.ui.motion.waveEnergy
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WavePlace
import dev.mako.vita.code.ui.theme.rememberWave

/** So high the signs of the phone stand in the picture. */
private val Clock = 32.dp

/** The upper end of a phone with the wave behind what really lies over it: the clock and signs, and a headline or the bar of a chat. */
@Composable
internal fun WavePreview(place: WavePlace, chat: Boolean, moving: Boolean, reduced: Boolean, onChat: (Boolean) -> Unit, onReduced: (Boolean) -> Unit) {
    val still = rememberStill()
    Column(Modifier.cardRow(RowEdge).fillMaxWidth().padding(8.dp)) {
        Text(stringResource(R.string.audit_preview), Vita.type.label, Modifier.padding(horizontal = RowEdge - 8.dp, vertical = 5.dp), color = Vita.colors.muted)
        // Nothing in it can be touched, and none of its words are true.
        Box(Modifier.fillMaxWidth().height(190.dp).clip(Squircle(18.dp)).background(Vita.colors.ground).clearAndSetSemantics { }) {
            // The list of this page has no say in it, nor has the wave above.
            key(chat) {
                CompositionLocalProvider(LocalHero provides remember { Hero() }) {
                    // A chat has the wave of Home, only behind the clock and as calm as one agent leaves it.
                    Wave(
                        rememberWave(LocalGraph.current.prefs, if (chat) WavePlace.Home else place), waveEnergy(if (chat) 1 else 2),
                        Modifier.fillMaxWidth().height(if (chat) Clock * 1.7f + 8.dp else 150.dp), running = moving && !still,
                    )
                }
            }
            Column {
                Signs()
                if (chat) ChatBar() else AtMostScale(1.3f) { Text(stringResource(R.string.audit_preview_home), Vita.type.headline, Modifier.padding(horizontal = 16.dp).padding(top = 52.dp), maxLines = 2) }
            }
        }
        Segments(listOf(stringResource(R.string.settings_wave_home), stringResource(R.string.settings_page_chat)), if (chat) 1 else 0, Modifier.padding(top = 8.dp)) { onChat(it == 1) }
    }
    ToggleRow(
        stringResource(R.string.audit_motion), reduced || still, enabled = !still,
        note = stringResource(if (still) R.string.audit_motion_phone else R.string.audit_motion_about), onChange = onReduced,
    )
}

/** A clock, the network and the battery, where Android has them. */
@Composable
private fun Signs() = AtMostScale(1f) {
    val ink = Vita.colors.ink
    Row(Modifier.fillMaxWidth().height(Clock).padding(horizontal = 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text("9:41", Vita.type.label)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(15.dp, 11.dp).drawBehind {
                val bar = 2.5.dp.toPx()
                for (step in 0..3) {
                    val high = size.height * (step + 1) / 4
                    drawRoundRect(ink, Offset(step * (size.width - bar) / 3, size.height - high), Size(bar, high), CornerRadius(1.dp.toPx()))
                }
            })
            Spacer(Modifier.size(22.dp, 11.dp).drawBehind {
                val line = 1.dp.toPx()
                val nub = 2.dp.toPx()
                val case = Size(size.width - nub - line, size.height - line)
                drawRoundRect(ink, Offset(line / 2, line / 2), case, CornerRadius(3.dp.toPx()), Stroke(line))
                drawRoundRect(ink, Offset(line * 2, line * 2), Size(case.width * 0.7f, size.height - line * 4), CornerRadius(1.5.dp.toPx()))
                drawRoundRect(ink, Offset(size.width - nub, size.height * 0.32f), Size(nub, size.height * 0.36f), CornerRadius(nub / 2))
            })
        }
    }
}

@Composable
private fun ChatBar() = AtMostScale(1.3f) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(Icons.Back, size = 22.dp)
        Text(stringResource(R.string.audit_preview_chat), Vita.type.title, Modifier.weight(1f), maxLines = 1)
        Icon(Icons.More, size = 22.dp)
    }
}
