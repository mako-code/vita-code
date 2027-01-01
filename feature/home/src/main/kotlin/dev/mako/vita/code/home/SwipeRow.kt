package dev.mako.vita.code.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.mako.vita.code.ui.kit.sideways
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val ButtonStep = 60.dp

/** From the edge of the screen, so a button has as much room to its card at the side as above and below. */
private val EdgeSpace = 20.dp

/** How much further than its buttons a row that is open stands, so they lie in the middle of what it leaves free. */
private val OpenSpace = 8.dp

/** How much of the row a pull must cover to run its first action on release. */
private const val ArmAt = 0.58f

/** How much of a pull a row follows that cannot do now what lies on that side. */
private const val Yields = 0.35f

@Stable
private class SwipeState(private val scope: CoroutineScope) {
    /** How far the row is pulled: below zero to the left, above it to the right. */
    var x by mutableFloatStateOf(0f)

    /** The side whose buttons were open when the finger came, as a sign. Closing them never reaches the other side. */
    var side = 0f

    val right get() = side > 0f || side == 0f && x > 0f
    var width by mutableFloatStateOf(1f)
    var armed by mutableStateOf(false)

    /** Set while the row goes although nobody has pulled it, so no button shows in passing. */
    var bare by mutableStateOf(false)
    private var job: Job? = null

    fun hold() {
        job?.cancel()
    }

    /** An action that turned out to have nothing to do must not leave an empty line behind. */
    suspend fun comeBackUnless(leaving: () -> Boolean) {
        delay(600)
        if (!leaving() && abs(x) >= width - 1f) {
            armed = false
            to(0f)
        }
    }

    fun to(target: Float, velocity: Float = 0f, then: () -> Unit = {}) {
        job?.cancel()
        // It swings back to its place and not past it.
        val right = if (x != 0f) x > 0f else target > 0f
        job = scope.launch {
            animate(x, target, velocity, Springs.settle()) { value, _ -> x = if (right) value.coerceAtLeast(0f) else value.coerceAtMost(0f) }
            then()
        }
    }
}

/**
 * A row that is pulled aside for its actions, to either side. The buttons grow out of the edge with the finger. Past
 * the arming point the first one snaps to the row and takes the whole space, and letting go runs it.
 */
@Composable
internal fun SwipeRow(
    id: String,
    swipe: RowSwipe?,
    ui: HomeUi,
    enabled: Boolean,
    onAction: (RowAction) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember { SwipeState(scope) }
    val collapse = remember { Animatable(1f) }
    val view = LocalView.current
    val run by rememberUpdatedState(onAction)
    val actions = swipe?.actions.orEmpty()
    val across = swipe?.across
    val held = swipe?.held == true
    val openWidth = with(LocalDensity.current) { (ButtonStep * actions.size + OpenSpace).toPx() }
    val acrossWidth = with(LocalDensity.current) { (ButtonStep + OpenSpace).toPx() }
    // So far that the button which holds on to the row is out with it.
    val step = with(LocalDensity.current) { ButtonStep.toPx() }
    val out = { state: SwipeState -> state.width + step }
    val open = ui.openSwipe == id
    val leaving = id in ui.leaving
    LaunchedEffect(open, enabled) { if (!open && !leaving && state.x != 0f) state.to(0f) }
    LaunchedEffect(leaving) {
        if (leaving) {
            state.bare = state.x == 0f
            state.hold()
            animate(state.x, if (state.x > 0f) out(state) else -out(state), 0f, Springs.quick()) { value, _ -> state.x = value }
            collapse.animateTo(0f, Springs.settle())
        } else if (collapse.value < 1f || state.x != 0f) {
            state.armed = false
            state.bare = false
            launch { collapse.animateTo(1f, Springs.settle()) }
            state.to(0f)
        }
    }
    val drag = { delta: Float ->
        val least = if (state.side > 0f || actions.isEmpty()) 0f else -state.width
        val most = if (state.side < 0f || across == null) 0f else if (held) acrossWidth else state.width
        state.x = (state.x + if (held && state.x + delta > 0f) delta * Yields else delta).coerceIn(least, most)
        val armed = (if (state.x > 0f) across.takeIf { !held } else swipe?.first) != null && abs(state.x) > state.width * ArmAt
        if (armed != state.armed) {
            state.armed = armed
            Haptics.tick(view)
        }
    }
    Box(
        modifier.fillMaxWidth().onSizeChanged { state.width = it.width.toFloat().coerceAtLeast(1f) }
            // Around the row as high as it still is. Below the last one nothing else would cover its buttons.
            .graphicsLayer { clip = collapse.value < 1f }
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, (placeable.height * collapse.value.coerceIn(0f, 1f)).toInt()) { placeable.place(0, 0) }
            }
            .sideways(
                id, enabled = enabled && (actions.isNotEmpty() || across != null) && !leaving,
                onStart = {
                    state.hold()
                    state.side = if (ui.openSwipe == id) sign(state.x) else 0f
                    if (ui.openSwipe != id) ui.openSwipe = null
                },
                onStop = { velocity ->
                    val right = state.right
                    val first = if (right) across else swipe?.first
                    val aside = if (right) acrossWidth else -openWidth
                    // Away from the middle, whichever side that is.
                    val outwards = if (right) velocity else velocity?.unaryMinus()
                    when {
                        velocity == null || outwards == null -> {
                            state.armed = false
                            if (ui.openSwipe == id) ui.openSwipe = null
                            // A row on its way out has its own way to go.
                            if (id !in ui.leaving) state.to(0f)
                        }
                        right && held -> {
                            ui.openSwipe = null
                            val asked = state.x > acrossWidth * 0.3f
                            state.to(0f, velocity)
                            if (asked && first != null) run(first)
                        }
                        state.armed && first != null -> {
                            ui.openSwipe = null
                            // Snoozing asks for a time first, so its row waits open behind the menu.
                            if (first.leaves) state.to(if (right) out(state) else -out(state), velocity) { scope.launch { state.comeBackUnless { id in ui.leaving } } } else {
                                state.armed = false
                                state.to(0f, velocity)
                            }
                            run(first)
                        }
                        outwards > 600f || (outwards > -600f && abs(state.x) > abs(aside) * 0.5f) -> {
                            ui.openSwipe = id
                            state.to(aside, velocity)
                        }
                        else -> {
                            if (ui.openSwipe == id) ui.openSwipe = null
                            state.to(0f, velocity)
                        }
                    }
                },
                onSlide = drag,
            ),
    ) {
        // Transparent buttons still receive taps through gaps in a card. Keep resting rows free
        // of press handlers, springs and drawing layers, and only build the side that is exposed.
        val showing by remember(state) { derivedStateOf { if (state.bare) 0f else sign(state.x) } }
        if (showing != 0f) {
            Box(Modifier.matchParentSize().clearAndSetSemantics { }) {
                val touched = { action: RowAction ->
                    ui.openSwipe = null
                    run(action)
                }
                val active = open && enabled && !leaving
                if (showing < 0f) actions.forEachIndexed { index, action ->
                    SwipeButton(action, state, side = -1, slot = actions.size - 1 - index, first = action == swipe?.first,
                        openWidth, Modifier.align(AbsoluteAlignment.CenterRight), held = false, active = active) { touched(action) }
                } else if (across != null) {
                    SwipeButton(across, state, side = 1, slot = 0, first = true, acrossWidth,
                        Modifier.align(AbsoluteAlignment.CenterLeft), held, active) { touched(across) }
                }
            }
        }
        Box(Modifier.fillMaxWidth().graphicsLayer { translationX = state.x }, content = content)
    }
}

/** Whether the row goes away when this runs. */
private val RowAction.leaves: Boolean
    get() = this != RowAction.Snooze && this != RowAction.Copy && this != RowAction.Read && this != RowAction.Unread && this != RowAction.Delete && this != RowAction.Discard

@Composable
private fun SwipeButton(action: RowAction, state: SwipeState, /** 1 for a row that is pulled to the right, -1 to the left. */ side: Int, slot: Int, first: Boolean, openWidth: Float, modifier: Modifier, held: Boolean, active: Boolean, onTap: () -> Unit) {
    val colors = Vita.colors
    val arm = remember { Animatable(0f) }
    LaunchedEffect(state.armed) { arm.animateTo(if (state.armed) 1f else 0f, Springs.bouncy()) }
    val danger = action == RowAction.Delete || action == RowAction.Discard
    val rest: Color = colors.lifted
    val full: Color = if (danger) colors.rose else colors.accent
    val step = with(LocalDensity.current) { ButtonStep.toPx() }
    val edge = with(LocalDensity.current) { EdgeSpace.toPx() }
    Box(
        modifier.absoluteOffset(x = (EdgeSpace + ButtonStep * slot) * side).width(ButtonStep).fillMaxHeight()
            .graphicsLayer {
                val pulled = state.x * side
                // Each button comes up once the row has cleared its place.
                val from = (edge + step * slot) * 0.55f
                val grown = ((pulled - from) / (step * 0.9f)).coerceIn(0f, 1f)
                val gone = if (first) 0f else arm.value.coerceIn(0f, 1f)
                scaleX = lerp(0.4f, 1f, grown) * (1f - 0.4f * gone)
                scaleY = scaleX
                alpha = if (state.bare) 0f else grown * (1f - gone)
                // Between open and armed the button leans after the finger. Armed, it holds on to the row's edge.
                val beyond = (pulled - openWidth).coerceAtLeast(0f)
                val beside = pulled - step * 0.62f - edge - step * slot
                translationX = side * if (first) lerp(beyond * 0.18f, beside, arm.value.coerceAtMost(1f)) else beyond * 0.3f
            }
            .then(if (active) Modifier.press(label = stringResource(action.label), onClick = onTap) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(44.dp).graphicsLayer {
                val push = if (first) arm.value else 0f
                scaleX = 1f + 0.14f * push
                scaleY = scaleX
            }.drawBehind { drawCircle(lerp(rest, full, if (first) arm.value.coerceIn(0f, 1f) else 0f), size.minDimension / 2, Offset(size.width / 2, size.height / 2)) },
            contentAlignment = Alignment.Center,
        ) {
            // The sign takes its other color together with the ground below it.
            val ink = if (danger) colors.rose else if (held) colors.faint else colors.ink
            Icon(action.icon, size = 21.dp, color = ink, modifier = Modifier.graphicsLayer { alpha = if (first) 1f - arm.value.coerceIn(0f, 1f) else 1f })
            if (first) Icon(action.icon, size = 21.dp, color = colors.onAccent, modifier = Modifier.graphicsLayer { alpha = arm.value.coerceIn(0f, 1f) })
        }
    }
}
