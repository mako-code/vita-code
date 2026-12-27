package dev.mako.vita.code.ui

import android.view.ViewConfiguration
import androidx.compose.animation.core.tween
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.menu.givesKeys
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest

/**
 * Touch for a row in a list. A soft light comes up behind it on touch down and lingers a moment, so
 * even the quickest tap is answered. In a card it fills the row's part of the card, which the row finds by itself.
 * Anywhere else it is a box [inset] from the sides. The row itself stays still, because text that shrinks under a
 * finger is hard to read. Only what is written on one that can be held settles by a hundredth until its menu grows out of it.
 * The light stays for as long as a real key has the focus on the row. Where a picture or a ground has [covered] it, a line round that shows the focus.
 */
fun Modifier.touchRow(
    enabled: Boolean = true,
    label: String? = null,
    inset: Dp = 12.dp,
    covered: Boolean = false,
    onLongPress: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val holds = onLongPress != null
    val view = LocalView.current
    val light = remember { RowLight() }
    val glow = light.glow
    val sunk = light.sunk
    light.ink = Vita.colors.ink
    light.holds = holds
    LaunchedEffect(source) {
        var rests = 0f
        source.interactions.collectLatest { event ->
            if (event is FocusInteraction) rests = if (event is FocusInteraction.Focus) 1f else 0f
            coroutineScope {
                when (event) {
                    is PressInteraction.Press -> { light.begin(); glow.animateTo(1f, tween(60)) }
                    is PressInteraction.Release -> {
                        glow.snapTo(1f)
                        glow.animateTo(rests, tween(320, delayMillis = 40))
                    }
                    // One that was held to the end gives its light to the menu, which lets it go on its way.
                    is PressInteraction.Cancel -> glow.animateTo(rests, tween(if (holds && sunk.value == 1f) 600 else 160))
                    is FocusInteraction -> { if (rests == 1f) light.begin(); glow.animateTo(rests, tween(if (rests == 1f) 60 else 160)) }
                }
            }
        }
    }
    if (holds) LaunchedEffect(source) {
        val until = ViewConfiguration.getLongPressTimeout()
        source.interactions.collectLatest { if (it is PressInteraction.Press) sunk.animateTo(1f, tween(until, delayMillis = 60)) else sunk.animateTo(0f, tween(180)) }
    }
    sheetRow().then(LightElement(light, inset)).then(if (covered) Modifier.keyRing(source, corner = 16.dp) else Modifier).givesKeys().combinedClickable(
        interactionSource = source, indication = null, enabled = enabled, onClickLabel = label, role = Role.Button,
        onLongClick = onLongPress?.let { action -> { Haptics.lift(view); action() } },
        onClick = onClick,
    )
}
