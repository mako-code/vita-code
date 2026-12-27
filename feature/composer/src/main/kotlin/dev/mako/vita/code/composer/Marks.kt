package dev.mako.vita.code.composer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.ui.dock.FieldWords
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.strand.LiveLight
import dev.mako.vita.protocol.onItsOwn
import dev.mako.vita.protocol.plainComposerText
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * What in the message is left to the user, as the field shows it: a soft line in the light of the wave under the words
 * that are proposed, and a dotted one under a question that still waits for them. The one the card stands at is brighter.
 */
@Stable
internal class Marks(private val draft: Draft) {
    /** The gap the card stands at, or -1. */
    var front: () -> Int = { -1 }

    /** Where [index] of the message stands in the text that is shown, in which chips are shorter. The field knows. */
    var shownAt: (Int) -> Int = { it }

    /** How strong each mark is, by the number of its gap. */
    private val lights = mutableStateListOf<Animatable<Float, AnimationVector1D>>()

    private fun wanted(index: Int): Float = draft.gaps.getOrNull(index)?.let { if (index == front()) 1f else if (it.marked) Rests else 0f } ?: 0f

    /** Lets the marks come, go and change their strength. */
    suspend fun live() = coroutineScope {
        snapshotFlow { draft.gaps.indices.map(::wanted) }.collect { wants ->
            while (lights.size > wants.size) lights.removeAt(lights.lastIndex)
            // With words that are new they are simply there, since those form with them.
            wants.drop(lights.size).forEach { lights += Animatable(it) }
            wants.forEachIndexed { index, to -> lights[index].let { if (it.targetValue != to) launch { it.animateTo(to, Springs.settle()) } } }
        }
    }

    fun light(index: Int): Float = lights.getOrNull(index)?.value ?: wanted(index)

    /** The lines of the gap with this number in [layout], from its first letter to its last on each of them. */
    fun lines(index: Int, layout: TextLayoutResult): List<Rect> = draft.gaps.getOrNull(index)?.let { layout.stretch(shownAt(it.start), shownAt(it.end)) }.orEmpty()

    /** The gap under a finger at [place]. A line of text is lower than a thumb is wide, so the room around it counts too. */
    fun under(place: Offset, layout: TextLayoutResult, reach: Float): Int? = draft.gaps.indices.filter { draft.gaps[it].marked || it == front() }
        .map { index -> index to lines(index, layout).minOfOrNull { it.away(place) } }.filter { (_, away) -> away != null && away <= reach }.minByOrNull { it.second!! }?.first

    /** How the words of a gap give way to others. */
    val rewording = Rewording()

    /** The words of the gap with this number, in the text that is shown. */
    fun words(index: Int): TextRange? = draft.gaps.getOrNull(index)?.let { TextRange(shownAt(it.start), shownAt(it.end)) }

    /** Every line of every mark as it is now in [layout]. */
    fun painted(layout: TextLayoutResult): List<Mark> = draft.gaps.flatMapIndexed { index, gap -> light(index).let { strength -> if (strength <= 0.01f) emptyList() else lines(index, layout).map { Mark(it, strength, gap.open) } } }

    fun DrawScope.draw(layout: TextLayoutResult, light: LiveLight) = painted(layout).forEach { mark(it, light) }

    internal companion object {
        /** A mark nobody looks at just now, beside the one the card stands at. */
        const val Rests = 0.55f
    }
}

/** One line of a mark, and how strong it is. */
internal class Mark(val line: Rect, val strength: Float, val open: Boolean)

internal fun DrawScope.mark(mark: Mark, light: LiveLight) {
    val (line, strength, open) = Triple(mark.line, mark.strength, mark.open)
    val wide = (if (open) 2.dp else 1.5.dp).toPx()
    val y = line.bottom - wide / 2
    val color = Brush.horizontalGradient(listOf(light.start, light.end), line.left, line.right)
    val from = Offset(line.left + wide / 2, y)
    val to = Offset(line.right - wide / 2, y)
    if (!open) return drawLine(color, from, to, wide, StrokeCap.Round, alpha = strength)
    // As many dots as fit, with one at each end.
    val steps = ((to.x - from.x) / (wide * 2.4f)).roundToInt().coerceAtLeast(1)
    for (step in 0..steps) drawCircle(color, wide / 2, Offset(from.x + (to.x - from.x) * step / steps, y), alpha = strength)
}

private fun Rect.away(place: Offset): Float = Offset(maxOf(left - place.x, place.x - right, 0f), maxOf(top - place.y, place.y - bottom, 0f)).getDistance()

/** One rectangle for each line that [start] until [end] stands on. */
internal fun TextLayoutResult.stretch(start: Int, end: Int): List<Rect> {
    if (end > layoutInput.text.length || start >= end) return emptyList()
    return (getLineForOffset(start)..getLineForOffset(end - 1)).mapNotNull { line ->
        val from = maxOf(start, getLineStart(line))
        // The space a line ends with has no width of its own.
        val to = minOf(end, getLineEnd(line, visibleEnd = true)) - 1
        if (to < from) return@mapNotNull null
        val a = getBoundingBox(from)
        val b = getBoundingBox(to)
        val inset = (getLineBottom(line) - getLineTop(line)) * 0.07f
        Rect(minOf(a.left, b.left), getLineTop(line) + inset, maxOf(a.right, b.right), getLineBottom(line) - inset)
    }
}

/**
 * The marks for whoever does not see them. Each lies where its words are and says what is asked, what stands there, and
 * that a touch changes it. A finger goes through them to the field.
 */
@Composable
internal fun SpokenMarks(draft: Draft, marks: Marks, words: FieldWords, modifier: Modifier, onOpen: (Int) -> Unit) {
    val open by remember(draft) { derivedStateOf { draft.gaps.mapIndexedNotNull { index, gap -> index.takeIf { gap.marked } } } }
    if (open.isEmpty()) return
    val unsaid = stringResource(R.string.composer_gap_unsaid)
    val what = stringResource(R.string.composer_gap_what)
    val change = stringResource(R.string.composer_gap_change)
    Layout({
        for (index in open) key(index) {
            Box(Modifier.semantics {
                val gap = draft.gaps.getOrNull(index) ?: return@semantics
                contentDescription = "${gap.question?.let(::onItsOwn) ?: what} ${if (gap.open) unsaid else plainComposerText(draft.string.substring(gap.start, gap.end))}"
                role = Role.Button
                onClick(change) { onOpen(index); true }
            })
        }
    }, modifier) { parts, constraints ->
        val layout = words.layout()
        val places = open.map { index -> layout?.let { marks.lines(index, it) }?.firstOrNull() }
        val placed = parts.mapIndexed { index, part -> part.measure(places.getOrNull(index)?.let { Constraints.fixed(it.width.roundToInt(), it.height.roundToInt()) } ?: Constraints.fixed(0, 0)) }
        layout(constraints.maxWidth, constraints.minHeight) { placed.forEachIndexed { index, part -> places.getOrNull(index)?.let { part.place((it.left + words.aside()).roundToInt(), it.top.roundToInt() - words.scrolled()) } } }
    }
}

/** Where the gap with this number is on the screen, for a card that grows out of it. */
internal fun Marks.place(index: Int, words: FieldWords): Rect? {
    val at = words.at?.takeIf { it.isAttached } ?: return null
    val line = words.layout()?.let { lines(index, it) }?.firstOrNull() ?: return null
    return line.translate(at.positionInRoot() + Offset(words.aside(), -words.scrolled().toFloat()))
}

@Composable
internal fun rememberMarks(draft: Draft): Marks = remember(draft) { Marks(draft) }.also { LaunchedEffect(it) { it.live() } }
