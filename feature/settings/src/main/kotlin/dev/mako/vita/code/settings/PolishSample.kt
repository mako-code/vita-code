package dev.mako.vita.code.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.PolishSign
import dev.mako.vita.code.ui.PolishState
import dev.mako.vita.code.ui.Squircle
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.DockOutline
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.polishButton
import dev.mako.vita.code.ui.polishEdge
import dev.mako.vita.code.ui.polishText
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.strand.polish
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.delay

/** So full it rests, which shows all of the light and asks for no frame. */
private const val Shown = 0.86f

/** A message box in the light of polishing. It stands still, and goes through all of it once for other colors or a touch. */
@Composable
internal fun PolishSample(modifier: Modifier) {
    val colors = Vita.colors
    val light = Vita.polish
    val state = remember { PolishState { "" } }
    val sign = remember { PolishSign() }
    var touches by remember { mutableIntStateOf(0) }
    val seen = remember { arrayOf<Any>(light, touches) }
    LaunchedEffect(light, touches) {
        val first = seen[0] == light && seen[1] == touches
        seen[0] = light
        seen[1] = touches
        if (!first && !state.still) {
            state.stop()
            state.fill(0, 620)
            state.start()
            state.empty()
            delay(1_600)
        }
        state.stop()
        state.charge.animateTo(Shown, Springs.settle())
    }
    Box(modifier.fillMaxWidth().clearAndSetSemantics { }.press { touches++ }.clip(Squircle(14.dp)).background(colors.ground).padding(12.dp)) {
        Column(Modifier.fillMaxWidth().background(colors.sheet, DockOutline).polishEdge(state, DockOutline), horizontalAlignment = Alignment.End) {
            Box(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 17.dp).polishText(state, height = false)) { Text(stringResource(R.string.settings_text_sample), Vita.type.body) }
            Spacer(
                Modifier.padding(4.dp).size(48.dp).polishButton(state).drawBehind {
                    drawCircle(if (state.busy) colors.lifted else colors.accent, 20.dp.toPx())
                    with(sign) {
                        ring(state, light)
                        words(if (state.busy) 1f else PolishSign.eased(state.charge.value) * 1.3f - 0.3f, if (state.busy) state.since else 0f, if (state.busy) colors.ink else colors.onAccent)
                    }
                },
            )
        }
    }
}
