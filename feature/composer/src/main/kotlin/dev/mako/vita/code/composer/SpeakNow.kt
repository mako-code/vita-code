package dev.mako.vita.code.composer

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Somebody touched the tile that starts a thread by voice, and the next message box that opens listens. It is said inside
 * the app and not in a link, or any web page could turn on the microphone.
 */
object SpeakNow {
    /** Long enough to unlock the phone. Whoever comes back later wants something else. */
    private const val Lasts = 60_000L
    private val asked = MutableStateFlow(0L)

    fun ask() { asked.value = SystemClock.elapsedRealtime().coerceAtLeast(1) }

    /** Runs [begin] once for each time it was asked, now or while this waits. */
    internal suspend fun follow(begin: () -> Unit): Nothing = asked.collect { at ->
        if (at != 0L && asked.compareAndSet(at, 0L) && SystemClock.elapsedRealtime() - at < Lasts) begin()
    }
}
