package dev.mako.vita.code.composer.play

import androidx.compose.runtime.Immutable
import dev.mako.vita.code.ui.play.Feeling

/** What the message box knows about this moment, as far as it is of interest to whoever sits on it. */
@Immutable
internal data class BoxNow(
    /** A request, a question or a limit waits for the user. */
    val asks: Boolean = false,
    /** The last turn failed, or the agent cannot go on. */
    val failed: Boolean = false,
    /** The thread is settled or snoozed. */
    val rests: Boolean = false,
    val online: Boolean = true,
    /** Somebody has written a moment ago, or is being listened to. */
    val writes: Boolean = false,
    /** The words are being polished, or something is being written for the user. */
    val helps: Boolean = false,
    val works: Boolean = false,
    /** How hard the model thinks, from 0 to 1. */
    val effort: Float = 0.5f,
)

/**
 * One feeling for all of it. What needs the user comes first, for the pet must never look busy then. Whoever writes is
 * looked at, also while the agent works.
 */
internal fun feelingOf(now: BoxNow): Feeling = when {
    now.asks -> Feeling.Ask
    now.writes -> Feeling.Listen
    now.helps -> Feeling.Work
    now.rests || !now.online -> Feeling.Sleep
    now.works -> Feeling.Work
    now.failed -> Feeling.Worry
    else -> Feeling.Idle
}
