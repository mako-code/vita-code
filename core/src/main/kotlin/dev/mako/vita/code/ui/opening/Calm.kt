package dev.mako.vita.code.ui.opening

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The lifecycle of the page beneath an opening. While the mark is on its way nothing new reaches that page, so that nothing
 * is composed there: the first answer of a computer changes most of Home at once, which takes several frames.
 */
internal class CalmLife : LifecycleOwner {
    override val lifecycle = LifecycleRegistry(this)
    private var real = Lifecycle.State.INITIALIZED
    var calm = false
        set(value) { if (field != value) { field = value; go() } }

    fun follow(state: Lifecycle.State) { real = state; go() }

    private fun go() {
        if (lifecycle.currentState == Lifecycle.State.DESTROYED) return
        val next = if (calm && real > Lifecycle.State.CREATED) Lifecycle.State.CREATED else real
        if (next != Lifecycle.State.INITIALIZED) lifecycle.currentState = next
    }
}

/** The lifecycle of the window itself, for what goes on moving under an opening. */
internal val LocalWindowLife = staticCompositionLocalOf<LifecycleOwner?> { null }

/**
 * Nonvisual work for the requested page can run while the launch wave holds updates
 * to the page underneath. Keep narrower owners, e.g. a retained tab, in control.
 */
@Composable
fun pageWorkOwner(): LifecycleOwner {
    val page = LocalLifecycleOwner.current
    return if (page === LocalOpening.current?.life) LocalWindowLife.current ?: page else page
}

/** The page that the [opening] lies over. */
@Composable
fun Beneath(opening: Opening?, content: @Composable () -> Unit) {
    if (opening == null) return content()
    val owner = LocalLifecycleOwner.current
    FollowWindow(opening.life, owner)
    CompositionLocalProvider(LocalWindowLife provides owner, LocalLifecycleOwner provides opening.life, content = content)
}

/** A retained tab keeps its scroll state, but its collectors only run while selected. */
@Composable
internal fun TabLife(selected: Boolean, content: @Composable () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val life = androidx.compose.runtime.remember(owner) { CalmLife().apply { calm = !selected } }
    androidx.compose.runtime.SideEffect { life.calm = !selected }
    FollowWindow(life, owner)
    CompositionLocalProvider(LocalLifecycleOwner provides life, content = content)
}

@Composable
private fun FollowWindow(life: CalmLife, owner: LifecycleOwner) {
    DisposableEffect(life, owner) {
        life.follow(owner.lifecycle.currentState)
        val follows = LifecycleEventObserver { _, _ -> life.follow(owner.lifecycle.currentState) }
        owner.lifecycle.addObserver(follows)
        onDispose { owner.lifecycle.removeObserver(follows) }
    }
}

/** What a page still waits for while the mark stands, however that goes then. */
@Stable
class Waits {
    /** So many wait for what they are about. */
    internal var many by mutableIntStateOf(0)

    val none: Boolean get() = many == 0

    /** Waits for the page, but not for longer than anybody would. False if it was not enough. */
    suspend fun over(): Boolean = withTimeoutOrNull(Patience) { snapshotFlow { many }.first { it == 0 } } != null

    private companion object {
        /** Milliseconds. */
        const val Patience = 400L
    }
}

/** Null where no mark stands before the page. */
val LocalWaits = staticCompositionLocalOf<Waits?> { null }

/** The mark stands until this page has what it is about, as long as that takes no longer than anybody would wait. */
@Composable
fun HoldsOpening(holds: Boolean) {
    val waits = LocalWaits.current ?: return
    DisposableEffect(waits, holds) {
        if (holds) waits.many++
        onDispose { if (holds) waits.many-- }
    }
}
