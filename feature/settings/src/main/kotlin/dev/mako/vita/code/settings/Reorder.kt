package dev.mako.vita.code.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.mako.vita.code.ui.CardRows
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.launch

/**
 * A short list whose order the user sets by holding the handle each row is given and carrying it. The others make
 * room as the row passes them. [onOrder] comes once, when the row is let go.
 */
@Composable
fun <T> ReorderColumn(items: List<T>, id: (T) -> String, name: (T) -> String, onOrder: (List<T>) -> Unit, row: @Composable (T, handle: @Composable () -> Unit) -> Unit) {
    var order by remember { mutableStateOf(items) }
    var held by remember { mutableStateOf<String?>(null) }
    var given by remember { mutableStateOf(items) }
    if (given != items && held == null) {
        given = items
        order = items
    }
    var offset by remember { mutableFloatStateOf(0f) }
    val heights = remember { HashMap<String, Int>() }
    val shifts = remember { HashMap<String, Animatable<Float, AnimationVector1D>>() }
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val latest by rememberUpdatedState(onOrder)
    val light = Vita.colors.lifted

    fun swap(from: Int, to: Int) {
        order = order.toMutableList().apply { add(to, removeAt(from)) }
    }

    fun drag(key: String, amount: Float) {
        offset += amount
        while (true) {
            val at = order.indexOfFirst { id(it) == key }
            val down = offset > 0
            val other = order.getOrNull(if (down) at + 1 else at - 1) ?: return
            val height = heights[id(other)]?.toFloat() ?: return
            if (kotlin.math.abs(offset) < height / 2) return
            swap(at, if (down) at + 1 else at - 1)
            offset += if (down) -height else height
            Haptics.tick(view)
            val own = heights[key]?.toFloat() ?: 0f
            shifts[id(other)]?.let { shift ->
                scope.launch {
                    shift.snapTo(shift.value + if (down) own else -own)
                    shift.animateTo(0f, Springs.spatial())
                }
            }
        }
    }

    fun move(key: String, by: Int): Boolean {
        val at = order.indexOfFirst { id(it) == key }
        if (at + by !in order.indices) return false
        swap(at, at + by)
        latest(order)
        return true
    }

    val up = stringResource(R.string.settings_move_up)
    val down = stringResource(R.string.settings_move_down)
    CardRows {
        order.forEach { item ->
            val own = id(item)
            key(own) {
                val shift = remember { Animatable(0f).also { shifts[own] = it } }
                val label = stringResource(R.string.settings_reorder, name(item))
                Box(
                    Modifier.zIndex(if (held == own) 1f else 0f).onSizeChanged { heights[own] = it.height }
                        .graphicsLayer { translationY = shift.value + if (held == own) offset else 0f }
                        .drawBehind { if (held == own) drawRoundRect(light, cornerRadius = CornerRadius(18.dp.toPx())) },
                ) {
                    row(item) {
                        Box(
                            // The grip ends where the values of other rows do, and its touch reaches over that.
                            Modifier.offset(x = 14.dp).slim().size(48.dp).semantics {
                                contentDescription = label
                                customActions = listOf(CustomAccessibilityAction(up) { move(own, -1) }, CustomAccessibilityAction(down) { move(own, 1) })
                            }.carried(
                                own,
                                onLift = {
                                    held = own
                                    offset = 0f
                                    true
                                },
                                onDrop = {
                                    val left = offset
                                    held = null
                                    offset = 0f
                                    scope.launch {
                                        shift.snapTo(left)
                                        shift.animateTo(0f, Springs.spatial())
                                    }
                                    latest(order)
                                },
                            ) { drag(own, it.y) },
                            contentAlignment = Alignment.Center,
                        ) { Icon(SettingsIcons.Grip, size = 20.dp, color = Vita.colors.faint) }
                    }
                }
            }
        }
    }
}

/**
 * Something in a page that is held and then carried. A finger that passes over it reads on, and one that only stops
 * the moving page lifts nothing. [onLift] answers whether there is something at that place. It has to be on what stays
 * where it is: an element that is made anew in another place loses its finger.
 */
@Composable
internal fun Modifier.carried(key: Any?, onLift: (Offset) -> Boolean, onDrop: () -> Unit, onCarry: (Offset) -> Unit): Modifier {
    val view = LocalView.current
    val lift by rememberUpdatedState(onLift)
    val drop by rememberUpdatedState(onDrop)
    val carry by rememberUpdatedState(onCarry)
    return pointerInput(key, view) {
        awaitEachGesture {
            val rests = awaitHold() ?: return@awaitEachGesture
            if (!lift(rests.position)) return@awaitEachGesture
            Haptics.lift(view)
            try {
                drag(rests.id) {
                    carry(it.positionChange())
                    it.consume()
                }
                currentEvent.changes.forEach { it.consume() }
            } finally {
                drop()
            }
        }
    }
}

/** Waits for a finger that comes to rest here, also where a tap does something else. One that stops the moving page has been taken by it. */
private suspend fun AwaitPointerEventScope.awaitHold(): PointerInputChange? {
    val down = awaitFirstDown(pass = PointerEventPass.Initial)
    // The tap takes the same event for itself, which is no reason to give up.
    awaitPointerEvent()
    return awaitLongPressOrCancellation(down.id)
}

/** Holding a row that also answers to a tap. The finger may go on into what [onHold] opens. */
@Composable
internal fun Modifier.held(onHold: () -> Unit): Modifier {
    val view = LocalView.current
    val hold by rememberUpdatedState(onHold)
    return pointerInput(view) {
        awaitEachGesture {
            if (awaitHold() == null) return@awaitEachGesture
            Haptics.lift(view)
            hold()
        }
    }
}
