package dev.mako.vita.code.ui.sign

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.motion.Beat
import dev.mako.vita.code.ui.motion.LocalCovered
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.orElse
import dev.mako.vita.code.ui.motion.rememberStill
import dev.mako.vita.code.ui.strand.smooth
import dev.mako.vita.code.ui.strand.toward
import kotlin.math.abs
import dev.mako.vita.protocol.ThreadStatus

/** What a thread does, as far as a tile can tell. */
enum class Going {
    /** Nothing runs, and nothing is wrong. */
    Rests, Works, Waits, Failed,

    /** At rest too, but in full color, where no thread is meant and outside of the app. Dim would look switched off there. */
    Shown;

    /** Its stream moves. */
    internal val flows: Boolean get() = this == Works || this == Waits

    companion object {
        fun of(status: ThreadStatus?): Going = when (status) {
            ThreadStatus.Approval, ThreadStatus.Input, ThreadStatus.Action, ThreadStatus.Request -> Waits
            ThreadStatus.Preparing, ThreadStatus.Working, ThreadStatus.Waiting -> Works
            ThreadStatus.Failed, ThreadStatus.Limited -> Failed
            // Nobody knows what goes on at a computer that does not answer.
            ThreadStatus.Connecting, ThreadStatus.Offline, ThreadStatus.Done, ThreadStatus.Ready, null -> Rests
        }
    }
}

/**
 * Where the stream of one thread is. Everything that shows the thread shares it, so a row, a menu and the head of a chat
 * are always in step. When the work ends it slows down and stays where it came to rest, for as long as anybody sees it.
 */
@Stable
internal class Current(private val key: String) {
    val pose = WindowPose()
    private val shares = FloatArray(Going.entries.size)
    /** Seen by whoever draws [settled], for without animations no frame tells of a new state. */
    private var going by mutableStateOf(Going.Rests)
    private var pace = 0f
    private var last = 0L

    /** How many show it, and since when nobody does. */
    var users = 0
    var left = SystemClock.uptimeMillis()

    /** Goes up with every frame in which it has moved. */
    var frame by mutableIntStateOf(0)
        private set

    /** It is as it always is at rest, and looks like every other one of its project. */
    val plain: Boolean get() = pose.time == 0.0 && !moves

    /** It is on its way, or still slows down. */
    val moves: Boolean get() = pace > 0f || paceOf(going) > 0f || shares[going.ordinal] < 1f

    /** Nothing on it is on its way from one state to the next, only the stream goes on. */
    val settled: Boolean get() = shares[going.ordinal] >= 1f && abs(pace - paceOf(going)) < 0.001f

    /** Stands at once where [now] leads to. For when nobody has seen it, and for people who turned animations off. */
    fun land(now: Going) {
        going = now
        shares.fill(0f)
        shares[now.ordinal] = 1f
        pace = paceOf(now)
        // Without animations it does not matter where it had stopped.
        if (!now.flows && users > 0) pose.time = 0.0
        // A list does not move in step.
        if (now.flows && pose.time == 0.0) pose.time = 1.0 + phaseOf(key) * Spread
        pose.stand(now)
        // Called while composing, which is not to be done again for it.
        Snapshot.withoutReadObservation { frame++ }
    }

    fun turn(now: Going) {
        going = now
    }

    /** One frame on, however many ask for it. */
    fun step(now: Long) {
        val since = (now - last) / 1e9f
        last = now
        if (since <= 0f) return
        val seconds = since.coerceAtMost(LongestFrame)
        pace = pace.toward(paceOf(going), if (paceOf(going) > pace) 2f else 1.5f, seconds)
        pose.time += seconds * pace
        for (i in shares.indices) shares[i] = if (i == going.ordinal) (shares[i] + seconds / Turns).coerceAtMost(1f) else (shares[i] - seconds / Turns).coerceAtLeast(0f)
        pose.works = smooth(shares[Going.Works.ordinal]) + smooth(shares[Going.Shown.ordinal])
        pose.waits = smooth(shares[Going.Waits.ordinal])
        pose.failed = smooth(shares[Going.Failed.ordinal])
        pose.rests = smooth(shares[Going.Rests.ordinal])
        frame++
    }

    companion object {
        /** Seconds from one state to the next. */
        private const val Turns = 0.8f
        private const val LongestFrame = 0.05f

        /** Streams of different threads begin within so many seconds of each other. */
        private const val Spread = 600.0

        /** After so many milliseconds without anybody who shows it nobody knows where it had stopped. */
        private const val Forgotten = 1_000L

        /** Its own seconds in one of ours. */
        private fun paceOf(going: Going) = when (going) {
            Going.Works -> 0.8f
            Going.Waits -> 0.5f
            else -> 0f
        }

        /** The ones that are shown or were a moment ago, by thread. Only touched on the main thread. */
        private val known = LinkedHashMap<String, Current>()

        fun of(key: String, going: Going): Current {
            val now = SystemClock.uptimeMillis()
            known.values.removeAll { it.users == 0 && now - it.left > Forgotten }
            val one = known.getOrPut(key) { Current(key) }
            if (one.users == 0) one.land(going)
            return one
        }
    }
}

/** Where the stream of a thread begins, from 0 to 1. The same after every start. */
internal fun phaseOf(key: String): Float = ((nameHash(key) * -1640531527) ushr 8) / (1 shl 24).toFloat()

/** The course of the stream of a thread without a project. A few are enough to tell neighbors apart, and each is drawn once. */
internal fun courseOf(key: String): Int = if (key.isEmpty()) 0 else (phaseOf(key) * Courses).toInt()

private const val Courses = 12

/** What a tile needs to draw its stream. */
internal class Flowing(val current: Current, private val front: Boolean, private val covered: () -> Boolean) {
    /** Whether anybody can see it move. Read while drawing: a tile under another page would otherwise have the window drawn for a thread that goes on up there. */
    val seen: Boolean get() = front && !covered()
}

/** The stream of the thread with this [key], which goes on while it [going] says so and somebody sees it. Without a key it is one of its own. */
@Composable
internal fun rememberCurrent(key: String, going: Going): Flowing {
    val current = remember(key) { if (key.isEmpty()) Current(key).apply { land(going) } else Current.of(key, going) }
    DisposableEffect(current) {
        current.users++
        onDispose { if (--current.users == 0) current.left = SystemClock.uptimeMillis() }
    }
    val seen = LocalOnTop.current && LocalTabShown.current
    val covered = LocalCovered.current
    if (rememberStill()) remember(current, going) { current.land(going) }
    else LaunchedEffect(current, going, seen) {
        current.turn(going)
        if (seen && current.moves) covered.orElse { if (current.moves) Beat.of.go { current.step(it); current.moves } }
    }
    return remember(current, seen, covered) { Flowing(current, seen, covered) }
}
