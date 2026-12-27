package dev.mako.vita.code.ui.strand

import androidx.compose.animation.core.animate
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Grip
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.LocalHero
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.feels
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How far a list is pulled down past its top. */
@Stable
private class Pull(private val limit: Float, private val scope: CoroutineScope) {
    /** Read while placing and drawing, so nothing is composed again. */
    var shift by mutableFloatStateOf(0f)
        private set
    private var back: Job? = null
    var held = false
        private set

    /** Goes up with every question, so that one answered at once is seen, too. */
    var asked by mutableIntStateOf(0)

    /** It was let go far enough, and the list is on its way back from that. */
    var spent = false
        private set

    /** 1 is far enough to ask when it is let go. */
    val share get() = (shift / limit).coerceIn(0f, 1f)

    /** Pulls by [by] pixels. Answers whether it has become far enough with that. */
    fun by(by: Float): Boolean {
        back?.cancel()
        if (!held && shift < 1f) spent = false
        held = true
        val before = share
        // It gets heavier the further it goes.
        val weight = if (by > 0f) 0.62f * (1.35f - shift / limit).coerceAtLeast(0.12f) else 0.62f
        shift = (shift + by * weight).coerceAtLeast(0f)
        if (shift == 0f) held = false
        return before < 1f && share >= 1f
    }

    /** Lets the list go back. Answers whether it was pulled far enough to ask. */
    fun let(): Boolean {
        held = false
        val asks = share >= 1f
        if (asks) spent = true
        back = scope.launch { animate(shift, 0f, animationSpec = Springs.settle()) { value, _ -> shift = value.coerceAtLeast(0f) }; spent = false }
        return asks
    }
}

/**
 * Pull a list down past its top and let go to ask again. A list below the [wave] has it show that: it rises with the
 * pull, and a light runs along it while the answer is on its way. Elsewhere a straight line does both, at [top], where
 * the list begins. [label] names the same action for TalkBack.
 */
@Composable
fun PullRefresh(refreshing: Boolean, label: String, onRefresh: () -> Unit, modifier: Modifier = Modifier, top: Dp = 0.dp, wave: Boolean = false, content: @Composable () -> Unit) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val pull = remember(density, scope) { Pull(with(density) { 64.dp.toPx() }, scope) }
    val ask by rememberUpdatedState(onRefresh)
    val busy by rememberUpdatedState(refreshing)
    val signs = LocalHero.current.pull.takeIf { wave }
    if (signs != null && LocalTabShown.current) DisposableEffect(signs, pull, refreshing) {
        signs.busy = refreshing
        signs.share = { pull.share }
        onDispose { signs.busy = false; signs.share = { 0f } }
    }
    val now by rememberUpdatedState {
        pull.asked++
        signs?.let { it.asked++ }
        ask()
    }
    val grip = remember { Grip() }
    val nested = remember(pull) {
        object : NestedScrollConnection {
            fun move(by: Float) { if (pull.by(by)) Haptics.tick(view) }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y >= 0 || !pull.held || source != NestedScrollSource.UserInput) return Offset.Zero
                move(available.y)
                return Offset(0f, available.y)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (available.y <= 0 || source != NestedScrollSource.UserInput || !grip.on || busy) return Offset.Zero
                move(available.y)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!pull.held) return Velocity.Zero
                if (pull.let()) {
                    Haptics.commit(view)
                    now()
                }
                return available
            }
        }
    }
    Box(modifier.feels(grip).nestedScroll(nested).semantics { customActions = listOf(CustomAccessibilityAction(label) { now(); true }) }) {
        Box(Modifier.graphicsLayer { translationY = pull.shift }) { content() }
        if (!wave) Line(pull, refreshing, Modifier.align(Alignment.TopCenter).padding(top = top + 6.dp, start = 24.dp, end = 24.dp))
    }
}

/** How long a light takes along the line, in seconds. */
private const val Way = 1.15f

/**
 * What the line shows, from frame to frame. The full line somebody has pulled dims into the quiet one, on which the
 * light then runs. It always runs its way to the end, so it is seen once, however quick the answer is.
 */
private class Light {
    var busy = false
    var asked = 0
    var runs = false
    var shown = 0f
    var at = 0f

    /** What is left of the full line that was pulled. */
    var full = 0f

    fun go(seconds: Float, asks: Int): Boolean {
        if (asks != asked) {
            asked = asks
            full = 1f
            shown = 1f
            if (!runs) { runs = true; at = 0f }
        } else if (busy && !runs) {
            runs = true
            at = 0f
        }
        if (runs) at += seconds / Way
        if (at >= 1f) if (busy) at -= 1f else { runs = false; at = 0f }
        shown = shown.toward(if (runs) 1f else 0f, if (runs) 12f else 7f, seconds)
        full = full.toward(0f, 7f, seconds)
        return runs || shown > 0f || full > 0f
    }
}

/** A line that grows from its middle with the pull, and goes back with it. While the answer is on its way a light runs along it. */
@Composable
private fun Line(pull: Pull, refreshing: Boolean, modifier: Modifier) {
    val color = Vita.wave.colors.body
    val light = Vita.wave.colors.light
    val state = remember { Light() }
    val flow = rememberFlow { state.go(it, pull.asked) }
    LaunchedEffect(refreshing, pull.asked) {
        state.busy = refreshing
        if (flow.still) {
            state.asked = pull.asked
            state.shown = if (refreshing) 1f else 0f
        }
        flow.wake()
    }
    Spacer(
        modifier.fillMaxWidth().height(2.dp).flows(flow).drawBehind {
            flow.follow()
            val round = CornerRadius(size.height / 2)
            val share = pull.share
            // It stands there in full until the light has heard of the question, and the way back belongs to the light.
            if (pull.asked != state.asked) drawRoundRect(color, cornerRadius = round)
            else if (share > 0f && !pull.spent) drawRoundRect(color, Offset(size.width * (1f - share) / 2, 0f), Size(size.width * share, size.height), round, alpha = 0.3f + 0.7f * share)
            val quiet = if (flow.still) 0.8f * state.shown else Quiet * state.shown + (1f - Quiet) * state.full
            if (quiet <= 0f) return@drawBehind
            drawRoundRect(color, cornerRadius = round, alpha = quiet)
            if (flow.still || !state.runs) return@drawBehind
            val long = size.width * 0.38f
            val head = (size.width + long) * state.at.coerceIn(0f, 1f)
            val mirrored = layoutDirection == LayoutDirection.Rtl
            fun x(along: Float) = if (mirrored) size.width - along else along
            val from = (head - long).coerceAtLeast(0f)
            val to = head.coerceAtMost(size.width)
            if (to > from) drawRoundRect(
                Brush.horizontalGradient(0f to Color.Transparent, 0.75f to color, 1f to light, startX = x(head - long), endX = x(head)),
                Offset(minOf(x(from), x(to)), 0f), Size(to - from, size.height), round, alpha = state.shown,
            )
        },
    )
}

/** How much of the line is there while the light runs along it. */
private const val Quiet = 0.2f
