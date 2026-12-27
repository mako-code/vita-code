package dev.mako.vita.code.ui.light

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.lerp
import dev.mako.vita.code.ui.motion.Springs
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull

/** The place of a light that goes from one thing to the next, and then stays on it wherever it moves. */
@Stable
class GoingLight {
    /** How much of the way to what it is on now it has gone. */
    private val way = Animatable(1f)
    private var who by mutableStateOf<Any?>(null)
    private var from: RoundRect? = null
    private var last: RoundRect? = null

    /** Where it comes from when it has been nowhere before. */
    var begins: RoundRect? = null

    /** The shape of the light now, read while drawing. [to] is where it should be. */
    fun now(next: Any?, to: RoundRect?): RoundRect? {
        if (to == null) return last
        val begun = from
        // Whoever is new is on the way from here on, also in the frame before the way begins.
        return (if (next != who) last ?: begins ?: to else if (begun == null || way.value >= 1f) to else lerp(begun, to, way.value)).also { last = it }
    }

    /** [onNew] hears of every new thing. */
    suspend fun follow(lit: () -> Any?, onNew: () -> Unit = {}): Unit = snapshotFlow(lit).filterNotNull().collectLatest { next ->
        if (who != next) {
            from = if (who == null) begins else last
            way.snapTo(if (from == null) 1f else 0f)
            who = next
            onNew()
        }
        way.animateTo(1f, Springs.spatial())
    }
}
