package dev.mako.vita.code.ui.light

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import dev.mako.vita.code.ui.motion.LocalOnTop

/**
 * The one thing on the page in front that the light runs round. The page says where that is, and whoever draws the
 * light under all pages reads it. So the light goes on from page to page.
 */
@Stable
class Lit {
    /** Tells one thing from the next. Null while there is none. */
    var who by mutableStateOf<Any?>(null)
        private set

    /** In the root, as is [view], outside of which nothing of it is seen. It stays when the thing has gone. */
    var at by mutableStateOf(Rect.Zero)
        private set
    var view by mutableStateOf<Rect?>(null)
        internal set
    var round by mutableStateOf(24.dp)
        private set
    var mood by mutableStateOf(RingMood.Calm)
        private set

    internal fun tell(one: Any, where: LayoutCoordinates, corner: Dp, how: RingMood) {
        at = Rect(where.positionInRoot(), where.size.toSize())
        who = one
        round = corner
        mood = how
    }

    internal fun leave(one: Any) { if (who === one) who = null }
}

/** Null where a page has to draw its light and its ground by itself. */
val LocalLit = staticCompositionLocalOf<Lit?> { null }

/** The light runs round this, in corners of [round], while it is [on] this part of the page. */
@Composable
fun Modifier.lit(round: Dp, mood: RingMood = RingMood.Calm, on: Boolean = true): Modifier {
    val lit = LocalLit.current ?: return ringed(round, mood)
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val front = LocalOnTop.current && on
    fun tell() { place[0]?.takeIf { it.isAttached }?.let { lit.tell(place, it, round, mood) } }
    if (front) SideEffect { tell() }
    DisposableEffect(lit) { onDispose { lit.leave(place) } }
    return onGloballyPositioned { place[0] = it; if (front) tell() }
}

/** What is lit scrolls in this. */
@Composable
fun Modifier.litView(on: Boolean = true): Modifier {
    val lit = LocalLit.current ?: return this
    val front = LocalOnTop.current && on
    return onGloballyPositioned { if (front) lit.view = it.boundsInRoot() }
}
