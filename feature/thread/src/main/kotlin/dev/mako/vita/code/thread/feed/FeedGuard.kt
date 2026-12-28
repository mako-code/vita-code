package dev.mako.vita.code.thread

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.tooling.ComposeToolingApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.CrashLog
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.chats.ReadUpTo
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow

/**
 * Keeps one row that can't be drawn from closing the app. A row that fails while it is measured, placed
 * or drawn gives way to a word about it, see [Guarded]. A failure while it is built ends all drawing of
 * the activity, so that is made anew without the row. When the row isn't known, the list is rebuilt once.
 * If that fails too, the conversation is left out, while the composer goes on working.
 */
@Stable
internal class FeedGuard {
    /** Rows that failed, with what they showed. One that changes gets another chance. */
    var broken by mutableStateOf(emptyMap<String, Line>())
        private set
    var stopped by mutableStateOf(false)
        private set

    /** Whether a failure outside a known row has already caused a rebuild. */
    var retriedUnknownRow = false
        private set

    /** The row that is being built right now. Only to be trusted while the list is measured. */
    var building: Line? = null

    /** The row that is known to have failed. */
    private var blamed: Line? = null

    /** The row that was left out last. One with layers of its own fails once more in the same frame, outside of [Guarded]. */
    private var skipped: Line? = null
    private var skippedAt = 0L

    /** Makes the activity anew. Null while no conversation is on screen. */
    var restart: (() -> Unit)? = null

    /** Where the reader is, or null at the end. */
    var place: (() -> Pair<String, Int>?)? = null

    /** Where the reader was when the activity was made anew, and null when it was not. */
    var resume: ReadUpTo? = null
        private set

    /** The activity is about to be made anew. Its reader comes back to this place. */
    fun leaves(place: Pair<String, Int>?) { if (!waiting) resume = ReadUpTo(place) }

    /** The reader is there again. */
    fun resumed() { resume = null }

    private var failures = 0
    private var failedAt = 0L
    private var last: Throwable? = null

    /** True between a failure and the new activity. Until then the old list must not be touched. */
    var waiting = false
        private set

    /** Leaves out [line], which failed outside of building. Nothing else is touched. */
    fun skip(line: Line, error: Throwable) {
        if (error is OutOfMemoryError) throw error
        if (buildingEnded()) {
            // Something in the row was built while it was measured.
            blamed = line
            throw error
        }
        CrashLog.survived(error, "a row of the conversation was left out", felt = false)
        broken = broken + (line.key to line)
        skipped = line
        skippedAt = SystemClock.elapsedRealtime()
    }

    /** False when there is nothing left to leave out. Then the failure is not the conversation's. */
    fun failed(error: Throwable, measuring: Boolean = false): Boolean {
        val now = SystemClock.elapsedRealtime()
        val row = blamed ?: building.takeIf { measuring } ?: skipped.takeIf { now - skippedAt < SameFrame }
        blamed = null
        building = null
        // The old activity's drawing reports the same failure once more when it ends.
        if (waiting || generateSequence(error) { it.cause }.take(20).any { it === last }) return true
        val restart = restart ?: return false
        if (stopped || error is OutOfMemoryError) return false
        last = error
        failures++
        if (failures > MostRows || row == null && retriedUnknownRow && now - failedAt < Again) stopped = true
        else if (row != null) broken = broken + (row.key to row)
        else retriedUnknownRow = true
        failedAt = now
        leaves(place?.invoke())
        waiting = true
        CrashLog.survived(error, if (stopped) "the conversation was left out" else if (row != null) "the conversation was built again without a row" else "the conversation was built again", felt = true)
        restart()
        return true
    }

    fun begin(restart: () -> Unit) {
        this.restart = restart
        waiting = false
    }

    fun tryAgain() {
        failures = 0
        retriedUnknownRow = false
        broken = emptyMap()
        stopped = false
    }

    companion object {
        private const val MostRows = 5
        private const val Again = 10_000L
        private const val SameFrame = 100L
        private const val Kept = 20

        // A failure can make the screen anew, so this outlives the screen.
        private val all = object : LinkedHashMap<String, FeedGuard>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<String, FeedGuard>) = size > Kept
        }

        @Synchronized
        fun of(environmentId: String, threadId: String): FeedGuard = all.getOrPut("$environmentId/$threadId") { FeedGuard() }
    }
}

/** Whether a failure has ended all building in this app. Only a new activity helps then. */
@OptIn(ComposeToolingApi::class)
private fun buildingEnded() = Recomposer.runningRecomposers.value.any { it.errorState.value != null }

/** Stands by for as long as the conversation is on screen. */
@Composable
internal fun Rescue(guard: FeedGuard) {
    val activity = LocalActivity.current
    DisposableEffect(guard, activity) {
        val restart: () -> Unit = {
            if (activity != null) Handler(Looper.getMainLooper()).post {
                if (!activity.isDestroyed && !activity.isFinishing) activity.recreate()
            }
        }
        val rescue = { error: Throwable -> guard.failed(error) }
        if (activity != null) {
            guard.begin(restart)
            CrashLog.rescue = rescue
        }
        onDispose {
            // The incoming page can own crash recovery before the outgoing one is disposed.
            // Each registration releases only the callbacks it installed.
            if (CrashLog.rescue === rescue) CrashLog.rescue = null
            if (guard.restart === restart) guard.restart = null
        }
    }
}

/** Goes around the list, whose rows are built while it is measured. */
internal fun Modifier.guardedBy(guard: FeedGuard, onHeight: (Int) -> Unit = {}): Modifier = layout { measurable, constraints ->
    val placed = if (guard.waiting) null else try {
        onHeight(constraints.maxHeight)
        // A row that was being prepared ahead can have been left half built.
        guard.building = null
        measurable.measure(constraints)
    } catch (error: Throwable) {
        if (!guard.failed(error, measuring = true)) throw error
        null
    }
    layout(placed?.width ?: constraints.maxWidth, placed?.height ?: constraints.maxHeight) { placed?.place(0, 0) }
}

/** One row, or the word that it is missing. It is measured, placed and drawn here, wherever that was asked for. */
@Composable
internal fun Guarded(guard: FeedGuard, line: Line, modifier: Modifier, row: @Composable () -> Unit) {
    if (guard.broken[line.key] == line) return BrokenRow(modifier, guard::tryAgain)
    Layout(
        {
            guard.building = line
            row()
            guard.building = null
        },
        modifier.drawWithContent {
            val before = drawContext.canvas
            val depth = before.nativeCanvas.saveCount
            val size = drawContext.size
            val density = drawContext.density
            val direction = drawContext.layoutDirection
            val layer = drawContext.graphicsLayer
            try {
                drawContent()
            } catch (error: Throwable) {
                before.nativeCanvas.restoreToCount(depth)
                drawContext.canvas = before
                drawContext.size = size
                drawContext.density = density
                drawContext.layoutDirection = direction
                drawContext.graphicsLayer = layer
                guard.skip(line, error)
            }
        },
    ) { measurables, constraints ->
        val placed = try {
            measurables.map { it.measure(constraints) }
        } catch (error: Throwable) {
            guard.skip(line, error)
            return@Layout layout(constraints.minWidth, constraints.constrainHeight(48.dp.roundToPx())) { }
        }
        layout(constraints.constrainWidth(placed.maxOfOrNull { it.width } ?: 0), constraints.constrainHeight(placed.sumOf { it.height })) {
            var y = 0
            try {
                placed.forEach {
                    it.place(0, y)
                    y += it.height
                }
            } catch (error: Throwable) {
                guard.skip(line, error)
            }
        }
    }
}

@Composable
internal fun BrokenRow(modifier: Modifier, onRetry: () -> Unit) {
    Box(modifier.fillMaxWidth().touchRow(label = say(R.string.thread_try_again), onClick = onRetry).heightIn(min = 48.dp).padding(horizontal = 24.dp), contentAlignment = Alignment.CenterStart) {
        Text(say(R.string.thread_row_broken), Vita.type.small, color = Vita.colors.muted)
    }
}
