package dev.mako.vita.code.data

import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The way from this phone's web views into a computer's localhost. Android has one for all web views of an app, so
 * while a preview holds it no other page that runs script may be alive: it would reach the same ports. Used on the
 * main thread.
 */
object LocalRoute {
    private var holders = 0
    private val leaving = CopyOnWriteArrayList<() -> Unit>()
    private val _held = MutableStateFlow(false)

    /** True from right before the way opens until it is closed again. Nobody makes a page that runs script meanwhile. */
    val held: StateFlow<Boolean> = _held.asStateFlow()

    /** [leave] is called right before the way opens. It has to end every page of its owner at once, not a moment later. */
    fun watch(leave: () -> Unit): Closeable {
        leaving += leave
        return Closeable { leaving -= leave }
    }

    /** Returns once every other page is gone. */
    fun hold() {
        holders++
        _held.value = true
        leaving.forEach { it() }
    }

    fun release() {
        holders = (holders - 1).coerceAtLeast(0)
        _held.value = holders > 0
    }
}
