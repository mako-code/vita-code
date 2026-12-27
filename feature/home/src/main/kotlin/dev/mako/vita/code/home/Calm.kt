package dev.mako.vita.code.home

import android.os.SystemClock
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay

/** Something in a list, in pixels from its upper edge. */
internal data class Lies(val key: Any, val top: Int, val bottom: Int)

/**
 * Whether a hand is on a list or has just been there, so that nothing moves under it. And what lay where before the
 * list last moved by itself: nobody takes aim again in the moment in which something slides under their finger, so a
 * touch goes to what lay there when the hand set out.
 */
@Stable
internal class Calm {
    internal var touched by mutableStateOf(false)
    internal var near by mutableStateOf(false)

    /** What a touch on the thing with this key does, or null when it leads nowhere. */
    var touch: (String) -> (() -> Unit)? = { null }

    /** Whether something on its way through the list covers another one with this key at this height. */
    var covers: (String, Float) -> Boolean = { _, _ -> false }

    /** Since when everything lay as it did, the newest last. One agent that ends moves the list several times in a row. */
    private val past = ArrayDeque<Pair<Long, List<Lies>>>()
    private var handAt = Long.MIN_VALUE / 2

    /** Where everything lies from now on, or null while the list scrolls, which is no movement of its own. */
    fun lies(places: List<Lies>?, at: Long) {
        if (places == null) return past.clear()
        if (past.lastOrNull()?.second == places) return
        if (touched || at - handAt < OwnMs) past.clear()
        past += at to places
        while (past.size > 1 && past[1].first <= at - ReactionMs) past.removeFirst()
    }

    fun hand(pressed: Boolean, at: Long) {
        touched = pressed
        handAt = at
    }

    /** What a finger that comes down at this height was meant for, when that is not what lies there now. */
    fun meant(y: Float, at: Long): (() -> Unit)? {
        fun List<Lies>.under() = firstOrNull { y >= it.top && y < it.bottom }
        val now = past.lastOrNull()?.second ?: return null
        val seen = (past.lastOrNull { it.first <= at - ReactionMs } ?: past.first()).second
        if (seen === now) return null
        val then = seen.under() ?: return null
        val key = then.key as? String ?: return null
        val here = now.under()
        if (here?.key == key && here.top == then.top && !covers(key, y)) return null
        return touch(key)
    }

    private companion object {
        /** So long a hand is on its way to what an eye has seen. */
        const val ReactionMs = 450L

        /** What moves so soon after a touch was moved by it. Everything else waits longer. */
        const val OwnMs = NearMs - 50
    }
}

/** A hand that has just been here is about to touch something, so nothing moves for a moment longer. */
private const val NearMs = 900L

/** [over] is the key of what lies above the rows while they pass below it. */
@Composable
internal fun rememberCalm(list: LazyListState, over: Any? = null): Calm {
    val calm = remember(list) { Calm() }
    LaunchedEffect(calm, calm.touched, list.isScrollInProgress) {
        if (calm.touched || list.isScrollInProgress) calm.near = true else { delay(NearMs); calm.near = false }
    }
    LaunchedEffect(calm) {
        snapshotFlow {
            if (list.isScrollInProgress) null
            else list.layoutInfo.let { info -> info.visibleItemsInfo.map { Lies(it.key, it.offset - info.viewportStartOffset, it.offset - info.viewportStartOffset + it.size) } }
                .let { all -> if (over == null) all else all.sortedBy { it.key != over } }
        }.collect { calm.lies(it, SystemClock.uptimeMillis()) }
    }
    return calm
}

/** On the list itself, whose upper edge everything is measured from. */
internal fun Modifier.calm(calm: Calm): Modifier = pointerInput(calm) {
    awaitPointerEventScope {
        try {
            while (true) {
                val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                calm.hand(changes.any { it.pressed }, SystemClock.uptimeMillis())
                val down = changes.singleOrNull()?.takeIf { it.changedToDownIgnoreConsumed() } ?: continue
                val act = calm.meant(down.position.y, SystemClock.uptimeMillis()) ?: continue
                // Used up, so that nothing below answers. The list can still be scrolled from here.
                down.consume()
                if (isTap()) act()
                calm.hand(currentEvent.changes.any { it.pressed }, SystemClock.uptimeMillis())
            }
        } finally {
            calm.touched = false
        }
    }
}

private suspend fun AwaitPointerEventScope.isTap(): Boolean {
    // The rest of the event that brought the finger, which is used up.
    awaitPointerEvent(PointerEventPass.Final)
    return withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() } != null
}
