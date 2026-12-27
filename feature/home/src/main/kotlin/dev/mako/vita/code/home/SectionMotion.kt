package dev.mako.vita.code.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.CardPlace
import dev.mako.vita.code.ui.motion.Springs
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * One edge for a whole run of rows. A row is either above the edge, below it, or the one it cuts.
 * Only the last of these has a part of its height. Words never scale and rounding happens once.
 */
private class FoldEdge(val rows: List<HomeItem>, opening: Boolean, visible: Map<Any, Int>, after: String) {
    val progress = Animatable(if (opening) 0f else 1f, visibilityThreshold = 0.0001f)
    private val heights = IntArray(rows.size) { visible[rows[it].key] ?: 0 }
    private var total = heights.sum()
    private var expanded = visible[after].takeUnless { opening }
    private var collapsed = visible[after].takeIf { opening }

    // At large type, the news can add a line. Let that line take its room on the very same spring.
    fun heading(open: Boolean) = Modifier.clipToBounds().layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        if (open) expanded = child.height else collapsed = child.height
        val from = collapsed ?: child.height
        val to = expanded ?: child.height
        val height = from + ((to - from) * progress.value.coerceIn(0f, 1f)).roundToInt()
        layout(child.width, height) { child.place(0, 0) }
    }

    fun row(index: Int): Modifier = Modifier.clipToBounds().layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        total += child.height - heights[index]
        heights[index] = child.height
        val fraction = progress.value.coerceIn(0f, 1f)
        var end = 0
        for (i in 0..index) end += heights[i]
        val height = (end - (total * (1f - fraction)).roundToInt()).coerceIn(0, child.height)
        layout(child.width, height) {
            if (height > 0) child.placeWithLayer(0, height - child.height)
        }
    }
}

/** [after] is a stable neighbour, normally the heading. Reversing keeps the edge and its speed. */
private class Run(val after: String, val edge: FoldEdge, val opening: Boolean, val endsCard: Boolean)

internal class Fold private constructor(val items: List<HomeItem>, private val runs: List<Run>) {
    val moving = runs.isNotEmpty()
    private val ends = runs.filter { it.endsCard }.mapTo(HashSet()) { it.after }
    private val bodies = buildMap {
        for (run in runs) {
            put(run.after, run.edge.heading(run.opening))
            run.edge.rows.forEachIndexed { index, item -> put(item.key, run.edge.row(index)) }
        }
    }

    /** Give the last folder or group its bottom padding on the spring, before its last child goes. */
    fun place(key: String, at: CardPlace?) = if (key in ends) at?.copy(last = true) else at

    /** Keep each animator registered, or the next frame brings the whole list back from below the viewport. */
    fun modifier(scope: LazyItemScope, fades: Boolean): Modifier = with(scope) {
        if (moving) Modifier.animateItem(fadeInSpec = null, placementSpec = null, fadeOutSpec = snap())
        else Modifier.settling(scope, fades)
    }
    fun body(key: String) = bodies[key] ?: Modifier

    suspend fun move() = coroutineScope {
        for (run in runs) launch {
            run.edge.progress.animateTo(if (run.opening) 1f else 0f, Springs.settle())
        }
    }

    companion object {
        fun still(items: List<HomeItem>) = Fold(items, emptyList())

        /** Never compose a whole long section just because, for one frame, each of its rows is zero high. */
        fun start(before: HomePage, page: HomePage, last: Fold, limit: Int, visible: Map<Any, Int>): Fold {
            val was = before.order.toHashSet()
            val now = page.order.toHashSet()
            val runs = last.runs.associateByTo(LinkedHashMap()) { it.after }
            fun changed(items: List<HomeItem>, other: Set<String>, opening: Boolean) {
                var i = 0
                while (i < items.size) {
                    val head = items[i++]
                    if (head.key !in other || i == items.size || items[i].key in other) continue
                    val from = i
                    while (i < items.size && items[i].key !in other) i++
                    val prior = runs[head.key]?.edge
                    if (head.key !in visible && prior == null && (from until i).none { items[it].key in visible }) continue
                    // Start at the viewport when the menu closes a section whose heading is already above it.
                    val first = if (opening || head.key in visible) from else (from until i).firstOrNull { items[it].key in visible } ?: from
                    val end = minOf(i, first + limit)
                    // Closing only peels back the rows on screen. Measuring more halfway through would move the edge.
                    val seen = (first until end).lastOrNull { items[it].key in visible }
                    val part = items.subList(first, if (opening || seen == null) end else seen + 1)
                    val edge = prior?.takeIf { it.rows.size <= i - from && it.rows.indices.all { j -> it.rows[j].key == items[from + j].key } }
                        ?: FoldEdge(part, opening, visible, head.key)
                    val ends = !opening && head.inCard && items.getOrNull(i)?.inCard != true
                    runs[head.key] = Run(head.key, edge, opening, ends)
                }
            }
            changed(before.entries, now, false)
            changed(page.entries, was, true)
            if (runs.isEmpty()) return still(page.entries)
            val skipping = HashSet<String>()
            val together = buildList {
                for (item in page.entries) {
                    if (item.key in skipping) continue
                    add(item)
                    val run = runs[item.key] ?: continue
                    if (run.opening) {
                        // Only the first screenful participates. The rest is still below the screen when it ends.
                        val from = page.order.indexOf(item.key) + 1 + run.edge.rows.size
                        for (i in from until page.entries.size) {
                            val key = page.entries[i].key
                            if (key in was) break
                            skipping += key
                        }
                    } else addAll(run.edge.rows.filter { it.key !in now })
                }
            }
            return Fold(together, runs.values.toList())
        }
    }
}

/** News, a search and the first look never play a fold. The visible keys are sampled just once, at the tap. */
@Composable
internal fun rememberFold(page: HomePage, list: LazyListState): Fold {
    val previous = remember { arrayOf(page) }
    val shown = remember { arrayOf(Fold.still(page.entries)) }
    val row = with(LocalDensity.current) { 48.dp.roundToPx() }
    val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]
    // Show all can be tapped while the shared filter heading is still folding.
    var motion by remember(page.state.sections, page.state.status, page.separateFilter) {
        val before = previous[0]
        val next = if (before.state.sections == page.state.sections || scale?.scaleFactor == 0f) null
        else Snapshot.withoutReadObservation {
            val info = list.layoutInfo
            Fold.start(before, page, shown[0], info.viewportSize.height / row + 2, info.visibleItemsInfo.associate { it.key to it.size })
        }
        mutableStateOf(next?.takeIf { it.moving })
    }
    val active = motion
    if (active != null) LaunchedEffect(active) {
        active.move()
        motion = null
    }
    val current = active ?: remember(page) { Fold.still(page.entries) }
    SideEffect { previous[0] = page; shown[0] = current }
    return current
}
