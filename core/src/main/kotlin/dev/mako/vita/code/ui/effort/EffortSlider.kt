package dev.mako.vita.code.ui.effort

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.keyRing
import dev.mako.vita.code.ui.kit.Meant
import dev.mako.vita.code.ui.kit.awaitMeant
import dev.mako.vita.code.ui.kit.slideOn
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.strand.light
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.abs
import kotlin.math.roundToInt

internal val SliderHeight = 56.dp

/** The track, and the white bar in it. */
private val TrackSide = 20.dp
private val TrackHeight = 44.dp
private val BarWidth = 44.dp
private val BarEdge = 4.dp

/**
 * Chooses the level: one broad track that can be taken hold of anywhere, with the white bar of the app in it. The bar
 * is under the finger at once, holds on to each level a little, and springs to the nearest one when it is let go.
 */
@Composable
fun EffortSlider(state: EffortState, label: String, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val last = state.levels.lastIndex
    if (last < 1) return
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val colors = Vita.colors
    val light = Vita.light.body
    val margin = with(LocalDensity.current) { (TrackSide + BarEdge + BarWidth / 2).toPx() }
    var pressed by remember { mutableStateOf(false) }
    val grown by animateFloatAsState(if (pressed || state.held) 1f else 0f, if (state.still) snap() else Springs.quick(), label = "bar")
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.fillMaxWidth().height(SliderHeight).semantics {
            contentDescription = label
            stateDescription = state.level?.name.orEmpty()
            progressBarRangeInfo = ProgressBarRangeInfo(state.index.toFloat(), 0f..last.toFloat(), last - 1)
            if (enabled) setProgress { state.take(it.roundToInt().coerceIn(0, last)) } else disabled()
        }.onKeyEvent { event ->
            if (!enabled || event.type != KeyEventType.KeyDown) return@onKeyEvent false
            when (event.key) {
                Key.DirectionRight -> state.step(if (rtl) -1 else 1)
                Key.DirectionLeft -> state.step(if (rtl) 1 else -1)
                Key.MoveHome -> state.step(-last)
                Key.MoveEnd -> state.step(last)
                else -> return@onKeyEvent false
            }
            true
        }.keyRing(source).focusable(enabled, source).pointerInput(state, rtl, enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                fun share(x: Float) = shareAt(x, size.width.toFloat(), margin, rtl)
                var dragging = false
                var released = false
                try {
                    // A finger that only scrolls the card on its way changes nothing, not even how it looks.
                    when (awaitMeant(down) { pressed = true }) {
                        // A tap goes to the level nearest to it.
                        Meant.Touch -> {
                            state.take(state.levels.nearest(share(down.position.x)))
                            currentEvent.changes.forEach { it.consume() }
                        }
                        Meant.Slide -> {
                            pressed = true
                            dragging = true
                            released = slideOn(down) { if (it.pressed) state.hold(share(it.position.x)) } != null
                        }
                        Meant.Nothing -> Unit
                    }
                } finally {
                    pressed = false
                    if (dragging) state.letGo(commit = released)
                }
            }
        }.drawWithCache {
            val end = size.width - margin
            val middle = size.height / 2
            val side = TrackSide.toPx()
            val edge = BarEdge.toPx()
            val high = TrackHeight.toPx()
            val wide = BarWidth.toPx()
            val dot = 2.dp.toPx()
            val squeeze = 9.dp.toPx()
            val ground = colors.lifted
            val round = CornerRadius(18.dp.toPx())
            val inner = 14.dp.toPx()
            val dim = if (enabled) 1f else 0.4f
            val behind = if (colors.dark) Color.White else colors.ink
            onDrawBehind {
                val place = state.place
                val x = margin + (end - margin) * place / last
                val fill = lerp(colors.sheet, light, (if (colors.dark) 0.34f else 0.3f) + 0.2f * state.levels.energyAt(place))
                scale(if (rtl) -1f else 1f, 1f, center) {
                    drawRoundRect(ground, Offset(side, middle - high / 2), Size(size.width - side * 2, high), round)
                    // It ends under the bar with the same corners, and at the lowest level there is none.
                    if (place > 0.01f) drawRoundRect(fill, Offset(side + edge, middle - high / 2 + edge), Size(x + wide / 2 - side - edge - dot, high - edge * 2), CornerRadius(inner), alpha = dim)
                    for (level in 0..last) {
                        val at = margin + (end - margin) * level / last
                        val free = ((abs(at - x) - wide / 2) / dot / 2).coerceIn(0f, 1f)
                        if (free > 0f) drawCircle(if (at < x) behind else colors.muted, dot, Offset(at, middle), alpha = free * 0.5f)
                    }
                    // Held, it takes the room around it. Pushed against an end it gives way to that side.
                    val more = 2.dp.toPx() * grown
                    val less = squeeze * (abs(state.past) * 5f).coerceAtMost(1f)
                    val left = x - wide / 2 - more + if (state.past > 0f) less else 0f
                    drawRoundRect(colors.accent, Offset(left, middle - high / 2 + edge - more), Size(wide + more * 2 - less, high - edge * 2 + more * 2), CornerRadius(inner + more), alpha = dim)
                }
            }
        },
    )
}
