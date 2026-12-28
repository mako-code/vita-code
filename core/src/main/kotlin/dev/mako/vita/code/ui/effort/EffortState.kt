package dev.mako.vita.code.ui.effort

import android.provider.Settings
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.motion.Beat
import kotlin.math.abs
import kotlinx.coroutines.delay

/** What the scene and the slider share: the level, and where the finger or the spring is between two levels. */
@Stable
class EffortState internal constructor(
    val levels: List<EffortLevel>,
    first: Int,
    internal val still: Boolean,
    private val view: View,
    from: Float = first.toFloat(),
    internal val motion: Beat = Beat.of,
    private val choose: (String) -> Unit,
) {
    internal var index by mutableIntStateOf(first)
    internal var held by mutableStateOf(false)
        private set
    private var finger by mutableFloatStateOf(Float.NaN)

    /** How far the bar still is from a finger that took hold somewhere else on the track. */
    private var gap by mutableFloatStateOf(0f)
    private var walled = false
    private var startIndex = first

    /** How far the finger has gone past an end, in shares of the track. To be read while drawing. */
    internal var past by mutableFloatStateOf(0f)
        private set
    private val rest = Animatable(from)

    /** Goes up with each step, so that the scene can answer it. */
    internal var steps by mutableIntStateOf(0)
        private set

    val level: EffortLevel? get() = levels.getOrNull(index)

    /** Where the bar stands, counted in levels. To be read while drawing. */
    internal val place: Float get() = finger.let { if (it.isNaN()) rest.value else it + gap }.coerceIn(0f, levels.lastIndex.coerceAtLeast(0).toFloat())

    /** The finger is at [share] of the slider, from 0 to 1, or past its ends. The level follows it at once. */
    fun hold(share: Float) {
        if (levels.size < 2) return
        val from = place
        val inside = share.coerceIn(0f, 1f)
        finger = giveWay(inside * levels.lastIndex)
        if (!held) {
            startIndex = index
            gap = if (still) 0f else from - finger
            held = true
        }
        past = share - inside
        take(levels.nearest(share))
        // The end is felt once each time the finger runs into it.
        if (abs(past) < 0.01f) walled = false else if (abs(past) > 0.05f && !walled) {
            walled = true
            Haptics.end(view)
        }
    }

    /** A slow drag can pause at several levels. Only the one released is a model change. */
    fun letGo(commit: Boolean = true) {
        if (!held) return
        held = false
        walled = false
        if (!commit) index = startIndex
        else if (index != startIndex) choose(levels[index].id)
    }

    fun step(by: Int) {
        if (levels.isNotEmpty()) take((index + by).coerceIn(levels.indices))
    }

    internal fun take(next: Int): Boolean {
        if (next == index || next !in levels.indices) return false
        index = next
        steps++
        // Accessibility actions can change the level without a key or touch event.
        motion.resume()
        Haptics.level(view, levels.shareOf(next), levels[next].endless)
        if (!held) choose(levels[next].id)
        return true
    }

    internal suspend fun settle() {
        if (held) {
            if (gap != 0f) animate(gap, 0f, animationSpec = spring(1f, 1_100f)) { value, _ -> gap = value }
            return
        }
        past = 0f
        if (!finger.isNaN()) {
            rest.snapTo(place)
            finger = Float.NaN
            gap = 0f
        }
        if (still) rest.snapTo(index.toFloat()) else rest.animateTo(index.toFloat(), spring(0.78f, 520f, 0.002f))
    }
}

/**
 * [chosen] is the id of the level in use. One that is not among [levels] shows the lowest.
 * The label, haptics and wave follow every step. [onChoose] gets a single choice at release,
 * or immediately for a tap, keyboard or accessibility action. A new [modelKey] ends the old drag.
 */
@Composable
fun rememberEffortState(levels: List<EffortLevel>, chosen: String?, modelKey: String? = null, onChoose: (id: String) -> Unit): EffortState {
    val view = LocalView.current
    val context = LocalContext.current
    val now by rememberUpdatedState(onChoose)
    val at = levels.indexOfFirst { it.id == chosen }.coerceAtLeast(0)
    val before = remember { arrayOfNulls<EffortState>(1) }
    val state = remember(levels, modelKey) {
        val still = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        // With the levels of another model the bar glides on from where it stands.
        val from = before[0]?.takeIf { it.levels.size > 1 && levels.size > 1 }?.let { it.place / it.levels.lastIndex * levels.lastIndex }
        EffortState(levels, at, still, view, from ?: at.toFloat()) { now(it) }.also { before[0] = it }
    }
    LaunchedEffect(state, at) { if (!state.held) state.index = at }
    // Reading each preview here would recompose the entire message box at every detent.
    val settled = if (state.held) -1 else state.index
    LaunchedEffect(state, settled) { state.settle() }
    // A choice that was not taken goes back to what is in use.
    LaunchedEffect(state, settled, at) {
        if (settled < 0 || settled == at) return@LaunchedEffect
        delay(1_500)
        state.index = at
    }
    return state
}
