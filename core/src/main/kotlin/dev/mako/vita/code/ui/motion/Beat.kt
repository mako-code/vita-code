package dev.mako.vita.code.ui.motion

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlin.coroutines.resume
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * The frames of everything that goes on without an end. While somebody touches the phone, and a moment after, that is
 * every frame of the screen. At rest they settle from 60 to 30 a second, and all draw in the same ones, so that the
 * frames between them are not drawn at all. What has an end, a spring or a scroll, asks for frames as usual.
 */
class Beat internal constructor(private val now: () -> Long) {
    private var touched = Long.MIN_VALUE / 2
    private var awake = now()
    private var lastWork = awake
    internal var wavePaused by mutableStateOf(false)
        private set

    /** When the frame was that this last drew in. */
    private var last = Long.MIN_VALUE / 2

    /** Frames a second the screen shows. Until it is known nothing is left out. */
    var hertz = 0f

    /** The most frames a second it can show, also while it shows fewer. */
    var most = 0f

    /** Frames a second while nobody touches the phone. The nearest that the screen can show evenly, and never fewer. */
    private var chosen = 0
    private var saving = false
    val rest: Float get() = when {
        chosen > 0 -> chosen.toFloat()
        saving || now() - awake >= IdleNanos -> Saving
        else -> Calm
    }

    /** A slow decoration doesn't need to slow the first frame of the next gesture. */
    val displayRest: Float get() = if (chosen > 0 || saving) rest else Calm

    /** Has [chosen] frames at rest, or with 0 as many as are good for the phone, which may be [saving] power. */
    fun choose(chosen: Int, saving: Boolean) {
        if (this.chosen != chosen || this.saving != saving) resume()
        this.chosen = chosen
        this.saving = saving
    }

    /** A page returning from the background should not start at its slowest pace. */
    fun resume() {
        awake = now()
        wavePaused = false
    }

    /** The header and reasoning waves can rest. Other animations keep using the frame clock.
     * Let it coast to a standstill over one second, without a timer to poll for work. */
    internal fun waveSpeed(quiet: Boolean): Float {
        if (chosen > 0) return 1f
        val at = now()
        if (!quiet) {
            lastWork = at
            if (wavePaused) wavePaused = false
            return 1f
        }
        val left = WaveRestNanos - (at - maxOf(awake, lastWork))
        if (left >= 1_000_000_000L) return 1f
        if (left <= 0L) {
            wavePaused = true
            return 0f
        }
        val t = left / 1e9f
        return t * t * (3f - 2f * t)
    }

    /** How often somebody has touched the phone. */
    var touches = 0
        private set

    fun touch() {
        touches++
        touched = now()
        awake = touched
        if (wavePaused) wavePaused = false
    }

    /** So many pages are being built, which needs the frames between more than the wave does. */
    private var building = 0

    /** All that moves on one clock goes along with the first of them, so a frame wakes the app once and not once for each. */
    private class Movers {
        // A step can add or cancel another mover. Copy on membership changes, never on a frame.
        var all = emptyList<Mover>()
        var led = false
        var resting: Job? = null
    }

    private class Mover(val step: (Long) -> Boolean) {
        var goes = true
        var waits: CancellableContinuation<Unit>? = null

        fun wake() {
            waits?.let { waits = null; it.resume(Unit) }
        }
    }

    private val movers = HashMap<MonotonicFrameClock?, Movers>()

    /** While only the small surface draws, it can ask for its own vsync without waking Compose. */
    internal class SurfaceFrames(val main: CoroutineDispatcher, val next: suspend (delayMs: Long) -> Long)
    internal var surface: SurfaceFrames? = null
        set(value) {
            if (field === value) return
            val before = field
            field = value
            // Return to the window on its very next frame, even midway through a long idle wait.
            if (before != null) movers.values.mapNotNull { it.resting }.forEach { it.cancel() }
        }

    /** While [block] runs a touch does not bring every frame back. */
    internal suspend fun <R> calmly(block: suspend () -> R): R {
        building++
        try { return block() } finally { building-- }
    }

    /** Calls [step] in every one of these frames for as long as it says that it goes on. Only from the main thread, as everything that draws. */
    suspend fun go(step: (Long) -> Boolean) {
        val clock = currentCoroutineContext()[MonotonicFrameClock]
        val group = movers.getOrPut(clock) { Movers() }
        val own = Mover(step)
        group.all += own
        var leads = false
        try {
            while (own.goes) {
                if (group.led && !leads) suspendCancellableCoroutine { own.waits = it }
                else {
                    leads = true
                    group.led = true
                    val idle = surface
                    if (idle == null || clock == null) frame { move(group, clock, it) }
                    else coroutineScope {
                        // One child for the entire rest. Cancelling just this wait keeps the
                        // leader and every follower alive for the regular window clock.
                        val resting = launch(idle.main) {
                            while (own.goes && surface === idle) {
                                val at = idle.next(pause())
                                if (surface === idle && !between(at)) {
                                    last = at
                                    move(group, clock, at)
                                }
                            }
                        }
                        group.resting = resting
                        try { resting.join() } finally { group.resting = null }
                    }
                }
            }
        } finally {
            own.goes = false
            group.all -= own
            if (leads) group.led = false
            // Also whoever does not lead passes it on: it may have been its turn just as it was told to stop.
            if (!group.led) group.all.firstOrNull()?.wake()
            if (group.all.isEmpty() && movers[clock] === group) movers.remove(clock)
        }
    }

    private fun move(group: Movers, clock: MonotonicFrameClock?, at: Long) {
        val now = group.all
        // What they change is told once, when all of them have moved.
        Snapshot.withMutableSnapshot {
            for (i in now.indices) {
                val one = now[i]
                if (one.goes) one.goes = one.step(at)
            }
        }
        for (i in now.indices) if (!now[i].goes) now[i].wake()
        if (clock != null) moved?.invoke(at)
    }

    /** Told once all of them have moved. */
    internal var moved: ((Long) -> Unit)? = null

    /** One such frame, for whoever only wants a few. */
    suspend fun <R> frame(onFrame: (Long) -> R): R {
        while (true) {
            val left = pause()
            if (left > 0) delay(left)
            var between = false
            var result: R? = null
            withInfiniteAnimationFrameNanos { at ->
                between = between(at)
                if (!between) {
                    last = at
                    result = onFrame(at)
                }
            }
            @Suppress("UNCHECKED_CAST")
            if (!between) return result as R
        }
    }

    /** Every so many frames of the screen are drawn. A screen with 90 frames a second shows all of them, since every other one would be too few. */
    private val each: Int get() = if (building == 0 && now() - touched < RestNanos) 1 else every(hertz, rest)

    /** Whoever was held up and comes too late waits for the next one, or it would from then on draw in the frames that the others leave out. */
    private fun between(at: Long): Boolean {
        val each = each
        if (each < 2) return false
        val since = (at - last) * hertz / 1e9
        return since in 0.0..FarApart && since.roundToInt() % each != 0
    }

    /** Milliseconds until the frame before the next one of these has gone by. Whoever asks then gets the next one, whenever it began. */
    private fun pause(): Long {
        val each = each
        if (each < 2) return 0
        val long = 1e9f / hertz
        val left = last + (long * (each - 0.5f)).toLong() - now()
        return if (left > long * each) 0 else (left + 999_999) / 1_000_000
    }

    companion object {
        const val Calm = 60f
        const val Saving = 30f

        private fun every(hertz: Float, rate: Float) = floor(hertz / rate + 0.02f).toInt().coerceAtLeast(1)

        /** The frames a second that a screen of [hertz] really shows when it is asked for [rate]. */
        fun shown(hertz: Float, rate: Float): Int = (hertz / every(hertz, rate)).roundToInt()

        /** All that a screen of [hertz] can show evenly and that still flow, from the fewest to the most. */
        fun rates(hertz: Float): List<Int> = generateSequence(1) { it + 1 }.map { (hertz / it).roundToInt() }.takeWhile { it >= Saving }.toList().asReversed()

        private const val RestNanos = 1_500_000_000L
        private const val IdleNanos = 8_000_000_000L
        private const val WaveRestNanos = 12_000_000_000L

        /** After so many frames nobody can tell any more which ones were drawn. */
        private const val FarApart = 12.0

        val of = Beat(System::nanoTime)
    }
}
