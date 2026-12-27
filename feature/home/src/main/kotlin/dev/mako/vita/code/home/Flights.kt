package dev.mako.vita.code.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import dev.mako.vita.protocol.BoardRow
import dev.mako.vita.protocol.BoardSection
import kotlin.math.abs
import kotlinx.coroutines.delay

/**
 * Cards on their way from one section to another. Until it lands a card says what it said where it came
 * from, in the same size, so that it flies as one thing. Only then it opens what is new.
 */
@Stable
internal class Flights {
    /** The section each of them left. */
    val from = mutableStateMapOf<String, BoardSection>()

    fun start(before: List<BoardRow>, after: List<BoardRow>) {
        val was = before.associate { it.key to it.section }
        for (row in after) {
            val old = was[row.key] ?: continue
            if (old != row.section) from[row.key] = old
        }
    }

    fun land(key: String) {
        from.remove(key)
        places.remove(key)
    }

    /** Where those on their way are on the screen. */
    val places = HashMap<String, Place>()

    /** Whether one of them passes over the card [key] at the height [y] of the screen. */
    fun covers(key: String, y: Float): Boolean = from.keys.any { it != key && places[it]?.at?.takeIf { place -> place.isAttached }?.boundsInRoot()?.let { bounds -> y >= bounds.top && y < bounds.bottom } == true }
}

/** A card that goes out of sight lands nowhere, and the others would wait for it for good. */
@Composable
internal fun ForgottenFlights(flights: Flights) {
    for (key in flights.from.keys) androidx.compose.runtime.key(key) {
        LaunchedEffect(key) {
            delay(Longest)
            flights.land(key)
        }
    }
}

private const val Longest = 1_400L

/** Waits until the card stands nearly still, wherever the list has put it. */
internal suspend fun Place.comesToRest() {
    var before = Float.NaN
    var at = withFrameMillis { it }
    val since = at
    while (true) {
        val now = withFrameMillis { it }
        val y = this.at?.takeIf { it.isAttached }?.positionInRoot()?.y ?: return
        val speed = abs(y - before) / (now - at).coerceAtLeast(1)
        if (now - since > Start && speed < Slow) return
        before = y
        at = now
    }
}

/** In the first moments it has not set out yet. */
private const val Start = 120L

/** Pixels in a millisecond. The last bit of its way it goes while it opens. */
private const val Slow = 0.16f
