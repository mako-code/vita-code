package dev.mako.vita.code.ui

import dev.mako.vita.code.core.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * What a wide window shows beside the lists right now, so a list can mark the row it belongs to.
 * Null on a phone, where the list and its detail are never on screen together. Read it while drawing.
 */
val LocalOpenRoute = staticCompositionLocalOf<() -> Route?> { { null } }

/**
 * Whether a screen stands next to the list it was opened from, with nothing under it to go back to.
 * Such a screen needs no back button. Read it while composing.
 */
val LocalBesideList = staticCompositionLocalOf<(Route) -> Boolean> { { false } }

/** The part of the window a screen stands in. Read it while composing. */
interface Pane {
    /** False while anything else shares the window, such as the rail or another pane. Only then may a screen hide the system bars. */
    val fillsWindow: Boolean

    /** Whether this screen can be made to fill the window, or be put back from it. */
    val canGrow: Boolean
    val grown: Boolean

    /** Grows over the whole window, or goes back to its place. Back does the latter as well. */
    fun toggle()
}

private object WholeWindow : Pane {
    override val fillsWindow = true
    override val canGrow = false
    override val grown = false
    override fun toggle() = Unit
}

val LocalPane = staticCompositionLocalOf<Pane> { WholeWindow }

/** Makes the screen fill the window and puts it back. Shows nothing where the screen already fills it. */
@Composable
fun PaneButton(modifier: Modifier = Modifier) {
    val pane = LocalPane.current
    if (!pane.canGrow) return
    IconButton(
        if (pane.grown) Icons.Shrink else Icons.Frame,
        stringResource(if (pane.grown) R.string.core_pane_shrink else R.string.core_pane_grow), modifier, onClick = pane::toggle,
    )
}
