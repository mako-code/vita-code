package dev.mako.vita.code.ui.motion

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The moment between a touch and the first move of the page it opens. The page is built in it, so its
 * growing edge uncovers words that are already there.
 */
@Stable
internal class Opening {
    /** Nothing moves yet. What is ready by now is simply there, and what comes later fades in. */
    var held by mutableStateOf(true)
        private set
    var built by mutableStateOf(false)

    /** The page and its composer are prepared separately, but share one frame clock. */
    var measuredAt: Long? = null
    private var waits by mutableIntStateOf(0)
    val preparingRows: Boolean get() = held && waits > 0

    /** The page is on its way already. */
    fun go() { held = false }

    /** Something on the page still composes its first rows. */
    fun expect() { waits++ }
    fun arrived() { waits-- }

    /** Returns once the page and its [bar] stand, or when it would feel like nothing had been touched. Rows that are on their way are worth a little more. */
    suspend fun wait(bar: () -> Boolean) {
        val stands = withTimeoutOrNull(PatienceMs) { stands(bar) } != null
        if (!stands && waits > 0) withTimeoutOrNull(RowsMs) { stands(bar) }
        held = false
    }

    private suspend fun stands(bar: () -> Boolean) = snapshotFlow { built && waits == 0 && bar() }.first { it }

    private companion object {
        const val PatienceMs = 160L
        const val RowsMs = 80L
    }
}

internal val LocalOpening = staticCompositionLocalOf<Opening?> { null }
