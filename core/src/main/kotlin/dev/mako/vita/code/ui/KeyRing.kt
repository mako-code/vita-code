package dev.mako.vita.code.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.menu.givesKeys
import dev.mako.vita.code.ui.theme.Vita

/** A line round what a real key has the focus on, where nothing lights up as rows do, [beyond] its edges. Once a finger is there again nothing shows it. */
fun Modifier.keyRing(source: InteractionSource, beyond: Dp = 0.dp, corner: Dp = 18.dp): Modifier = composed {
    val focused by source.collectIsFocusedAsState()
    val mode = LocalInputModeManager.current
    val ink = Vita.colors.ink
    val ground = Vita.colors.ground
    drawWithContent {
        drawContent()
        if (!focused || mode.inputMode != InputMode.Keyboard) return@drawWithContent
        // The second one is seen where the first is not, on a white button.
        line(ink, -beyond.toPx(), corner)
        line(ground, 2.dp.toPx() - beyond.toPx(), corner)
    }
}

/** A touch on words that stay as they are. */
internal fun Modifier.touchWords(enabled: Boolean = true, label: String? = null, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    keyRing(source, 6.dp).givesKeys().clickable(source, indication = null, enabled = enabled, onClickLabel = label, role = Role.Button, onClick = onClick)
}

private fun ContentDrawScope.line(color: Color, inside: Float, round: Dp) {
    val wide = 2.dp.toPx()
    val from = inside + wide / 2
    val half = size.minDimension / 2
    // A sign is round.
    val corner = (if (size.maxDimension <= 56.dp.toPx()) half else minOf(round.toPx(), half)) - from
    if (corner > 0f) drawRoundRect(color, Offset(from, from), Size(size.width - from * 2, size.height - from * 2), CornerRadius(corner), Stroke(wide))
}
