package dev.mako.vita.code.composer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.mako.vita.code.ui.dock.FieldWords
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * How the field looks at one moment: its text as it is laid out, what lies [under] it, and where in it the words are
 * that change. [scroll] and [height] are those of the field, and [aside] is how far from its left edge the text begins.
 */
internal class Look(val text: TextLayoutResult, words: TextRange, val scroll: Int, val height: Int, val aside: Float, val under: DrawScope.() -> Unit) {
    /** With the marks right beside them. A comma lies half under some letters, so it can't be left behind. */
    val words: TextRange = text.layoutInput.text.let { all ->
        fun mark(at: Int) = all.getOrNull(at)?.let { !it.isWhitespace() && !it.isLetterOrDigit() } == true
        var start = words.start
        var end = words.end
        while (mark(start - 1)) start--
        while (mark(end)) end++
        TextRange(start, end)
    }

    /** From the lower edge of the field, which stays where it is while the box grows. */
    fun up(y: Float): Float = y - scroll - height
}

/**
 * Words on one line that go one way together. [from] says how far they are from where [look] has them when they set out.
 * Those that hang from the upper edge of the box go up and down with it, and only what follows them does not.
 */
internal class Piece(val look: Look, val box: Rect, val from: Offset, val seen: Float, val way: Way, val start: Int, val end: Int, val hangs: Boolean = true) {
    enum class Way { Stays, Goes, Comes }
}

/**
 * Lets some words in the middle of a message become others. The old ones go, then the words around them move to their
 * new place, and then the new ones come. A word that has to change its line does not fly across the others: it goes and
 * comes as well. So no two words ever lie on each other. The box grows meanwhile as it always does.
 */
@Stable
internal class Rewording {
    /** The look of the field now. The field knows. */
    var look: (gap: Int) -> Look? = { null }

    /** How much of a height the box shows. */
    var edge: (Int) -> Int = { it }

    private var gap = -1
    private var typed = false
    private var from: Look? = null
    private var to: Look? = null
    private var carried: List<Piece> = emptyList()
    private var scrolled = 0f
    private var pieces: List<Piece> = emptyList()

    /** Goes on with every change that is to be seen. */
    private var turn by mutableStateOf(0)
    private var time by mutableFloatStateOf(Rest)

    /** When the pieces set out that are on their way now. */
    private var began = 0f
    private val gone: Float get() = time - began
    private var still = false
    private var dp = 1f
    val moves: Boolean get() = time < Rest

    /** The field keeps its height until the old words are gone. */
    private val holds by derivedStateOf { time < Out }

    /** Call it right before the words of [gap] change. Those that are only [typed] on stay, as long as nothing else has to move. */
    fun begin(gap: Int, typed: Boolean) {
        if (still) return
        if (moves && typed && gap == this.gap) return
        val now = look(gap) ?: return
        val under = moves
        carried = if (under) at(now.height).filter { it.seen > 0.02f } else emptyList()
        scrolled = if (under) scroll() else now.scroll.toFloat()
        this.gap = gap
        this.typed = typed
        from = now
        to = null
        pieces = emptyList()
        began = 0f
        time = 0f
        turn++
    }

    private suspend fun run() {
        still = (kotlin.coroutines.coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) == 0f
        if (turn == 0 || !moves) return
        val start = withFrameNanos { it }
        // The box goes on a spring of its own. Until it has arrived nobody lets go of what hangs from it.
        while (gone < All || gone < Late && !arrived()) time = withFrameNanos { it - start } / 1e6f
        rest()
    }

    private fun arrived(): Boolean = to?.height?.let { abs(edge(it) - it) <= 0 } != false

    private fun rest() {
        time = Rest
        from = null
        to = null
        carried = emptyList()
        pieces = emptyList()
    }

    /** Finds out who goes where, once the new words are laid out. False while they are not, and where there is nothing to see. */
    private fun aim(height: Int): Boolean {
        val before = from ?: return false
        val now = look(gap) ?: return false
        val last = to
        if (now.text === before.text || now.text === last?.text) return true
        val most = Flight * now.text.layoutInput.density.density
        /** Whether a letter more moves nothing but what follows it on its line. */
        fun easy(old: Look, all: List<Piece>) = old.height == now.height && old.scroll == now.scroll && all.all { piece ->
            piece.way == Piece.Way.Stays || (if (piece.look === old) old.words else now.words).let { piece.start >= it.start && piece.end <= it.end }
        }
        if (last != null && !easy(last, ways(last, now, typed = true, most = most))) {
            // Typed on while all is still on its way, and a word has to go to yet another line. It sets out anew from where it is.
            carried = at(height).filter { it.seen > 0.02f }
            scrolled = scroll()
            from = last
            typed = true
            began = time
        }
        val old = from!!
        to = now
        pieces = ways(old, now, typed, carried, most)
        // Otherwise the letter is simply there.
        if (typed && last == null && carried.isEmpty() && easy(old, pieces)) { rest(); return false }
        return true
    }

    private fun left(): Float = if (gone >= All) 0f else (1f - spring(gone - Out)) * (1f - ((gone - Out).coerceAtLeast(0f) / (All - Out)).let { it * it * it * it })
    private fun scroll(): Float = lerp(scrolled, (to?.scroll ?: 0).toFloat(), 1f - left())

    /** Every piece where it is at this moment, in the coordinates of a field that is [height] high. */
    private fun at(height: Int): List<Piece> {
        val before = from ?: return emptyList()
        if (to == null) return emptyList()
        val left = left()
        val shown = edge(if (holds) before.height else height)
        // The new words wait until their place is free, however far the others have to go.
        val near = maxOf(if (holds) 0f else abs(height - shown).toFloat(), (pieces.maxOfOrNull { max(abs(it.from.x), if (it.hangs) 0f else abs(it.from.y)) } ?: 0f) * left, abs(scroll() - (to?.scroll ?: 0)))
        val free = 1f - smooth((near - Near * dp) / (Far * dp))
        return pieces.map { piece ->
            val seen = when (piece.way) {
                Piece.Way.Stays -> piece.seen + (1f - piece.seen) * smooth(gone / All)
                Piece.Way.Goes -> piece.seen * (1f - smooth(gone / Out))
                Piece.Way.Comes -> smooth((gone - Come) / (All - Come)) * free
            }
            val down = if (piece.hangs) piece.look.scroll - scroll() + piece.look.height - shown else piece.from.y * left
            Piece(piece.look, piece.box, Offset(if (piece.way == Piece.Way.Goes) piece.from.x else piece.from.x * left, down), seen, piece.way, piece.start, piece.end, piece.hangs)
        }
    }

    /** What can be seen now, for whoever wants to know: the words, where they are from the lower edge, and how clearly. */
    fun seen(height: Int): List<Triple<String, Rect, Float>> = at(height).filter { it.seen > 0f }.map { Triple(it.look.text.layoutInput.text.substring(it.start, it.end), it.box.translate(it.from), it.seen) }

    private fun ContentDrawScope.fly() {
        val high = size.height.roundToInt()
        val shown = edge(if (holds) from?.height ?: high else high)
        clipRect(top = size.height - shown, bottom = size.height) {
            val all = at(high).ifEmpty { from?.let { listOf(whole(it)) }.orEmpty() }
            translate(top = size.height) {
                for (piece in all) if (piece.seen > 0.004f) draw(piece)
            }
        }
    }

    private fun DrawScope.draw(piece: Piece) {
        dp = 1.dp.toPx()
        val out = dp
        val box = piece.box
        translate(piece.from.x, piece.from.y) {
            clipRect(box.left - out, box.top, box.right + out, box.bottom) {
                val faint = piece.seen < 0.996f
                if (faint) drawContext.canvas.saveLayer(Rect(box.left - out, box.top, box.right + out, box.bottom), Paint().apply { alpha = piece.seen })
                // Back to where the layout begins, seen from the lower edge.
                translate(piece.look.aside, piece.look.up(0f)) {
                    piece.look.under(this)
                    drawText(piece.look.text)
                }
                if (faint) drawContext.canvas.restore()
            }
        }
    }

    @Composable
    fun Modifier.moves(words: FieldWords?): Modifier {
        if (words != null) edge = { words.edge(it) }
        LaunchedEffect(this@Rewording, turn) { run() }
        return this.layout { measurable, constraints ->
            val inside = measurable.measure(constraints)
            val held = if (holds) from?.height else null
            val height = held ?: inside.height
            layout(inside.width, height) { inside.place(0, height - inside.height) }
        }.drawWithContent { if (moves && aim(size.height.roundToInt())) fly() else drawContent() }
    }

    companion object {
        /** In milliseconds: the old words are gone, the new ones begin to come, and all is done. */
        const val Out = 70f
        const val Come = Out + 150f
        const val All = Come + 130f
        private const val Late = 1_000f
        private const val Rest = Float.MAX_VALUE

        /** In dp: how far something may still have to go when the new words can be seen whole, and at all. */
        private const val Near = 1f
        private const val Far = 5f

        /** In dp: a word that would have to go further on its line than this goes and comes instead. */
        private const val Flight = 120f

        private fun smooth(value: Float): Float = value.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

        /** How far the spring of the box is after [ms], so that words that move aside go with it. */
        internal fun spring(ms: Float): Float {
            if (ms <= 0f) return 0f
            val seconds = ms / 1_000f
            val fast = 20.494f
            val damped = fast * 0.5103f
            return 1f - exp(-0.86f * fast * seconds) * (cos(damped * seconds) + 0.86f / 0.5103f * sin(damped * seconds))
        }

        private fun whole(look: Look) = Rect(0f, look.up(0f), look.aside + look.text.size.width, look.up(look.text.size.height.toFloat())).let { Piece(look, it, Offset.Zero, 1f, Piece.Way.Stays, 0, look.text.layoutInput.text.length) }

        /** Who goes where from one look to the other. What is [carried] was still on its way when this began. */
        internal fun ways(before: Look, after: Look, typed: Boolean, carried: List<Piece> = emptyList(), most: Float = Float.MAX_VALUE): List<Piece> {
            val old = before.text
            val new = after.text
            val was = old.layoutInput.text
            val now = new.layoutInput.text
            // What was typed on stands there already.
            val kept = if (typed) (0 until min(before.words.length, after.words.length)).takeWhile { was[before.words.start + it] == now[after.words.start + it] }.size else 0
            val head = min(before.words.start, after.words.start) + kept
            val by = after.words.end - before.words.end
            val all = ArrayList<Piece>()
            // The line feeds around the words are the borders of what has to be set anew.
            val first = was.lastIndexOf('\n', (before.words.start - 1).coerceAtLeast(-1)).let { if (before.words.start == 0) 0 else it + 1 }
            val last = was.indexOf('\n', before.words.end).let { if (it < 0) was.length else it + 1 }
            fun line(look: Look, at: Int) = look.text.getLineForOffset(at)
            /** Where a letter of the old look is drawn at this moment, and how clearly. */
            fun shifted(at: Int): Pair<Offset, Float> = carried.firstOrNull { it.look.text === old && at in it.start until it.end }?.let { it.from to it.seen } ?: (Offset.Zero to if (carried.isEmpty()) 1f else 0f)
            fun block(from: Int, to: Int, shift: Int, hangs: Boolean) {
                if (from >= to) return
                val top = after.text.getLineTop(line(after, from + shift))
                val box = Rect(0f, after.up(top), after.aside + new.size.width, after.up(after.text.getLineBottom(line(after, to + shift - 1))))
                val down = if (hangs) 0f else before.up(old.getLineTop(line(before, from))) + shifted(from).first.y - after.up(top)
                all += Piece(after, box, Offset(0f, down), 1f, Piece.Way.Stays, from + shift, to + shift, hangs)
            }
            block(0, first, 0, hangs = true)
            block(last, was.length, by, hangs = false)
            val olds = Letters(before, first, last)
            val news = Letters(after, first, last + by)
            // A line that runs both ways can turn its words round when one of them changes.
            val mixed = olds.mixed || news.mixed
            fun back(at: Int): Int = if (at < head) at else at - by

            /** Whether the letter at [at] of the old text finds its place on the line it is on. */
            fun stays(at: Int): Boolean {
                if (at in head until before.words.end || shifted(at).second < 0.05f) return false
                val then = if (at < head) at else at + by
                if (olds.line(at) != news.line(then)) return false
                return abs(olds.box(at).left + shifted(at).first.x - news.box(then).left) < if (mixed) 0.5f else most
            }
            fun runs(text: CharSequence, range: IntRange, split: (Int, Int) -> Boolean, each: (Int, Int) -> Unit) {
                var start = range.first
                while (start <= range.last) {
                    var end = start + 1
                    while (end <= range.last && !split(end - 1, end)) end++
                    // Room between words is no ink, and beside it stands what goes another way.
                    val from = (start until end).firstOrNull { !text[it].isWhitespace() }
                    if (from != null) each(from, (start until end).last { !text[it].isWhitespace() } + 1)
                    start = end
                }
            }
            if (first < last) runs(was, first until last, { a, b -> stays(a) != stays(b) || olds.line(a) != olds.line(b) || shifted(a) != shifted(b) || stays(a) && abs(shift(olds, news, a, head, by) - shift(olds, news, b, head, by)) > 0.5f }) { start, end ->
                val (aside, seen) = shifted(start)
                if (stays(start)) {
                    val then = if (start < head) start else start + by
                    all += Piece(after, news.box(then, then + end - start), Offset(olds.box(start).left + aside.x - news.box(then).left, 0f), seen, Piece.Way.Stays, then, then + end - start)
                } else if (seen > 0f) all += Piece(before, olds.box(start, end), Offset(aside.x, 0f), seen, Piece.Way.Goes, start, end)
            }
            val until = last + by
            fun comes(at: Int) = at in head until after.words.end || !stays(back(at))
            if (first < until) runs(now, first until until, { a, b -> comes(a) != comes(b) || news.line(a) != news.line(b) }) { start, end ->
                if (comes(start)) all += Piece(after, news.box(start, end), Offset.Zero, 0f, Piece.Way.Comes, start, end)
            }
            // What was on its way out goes on doing so.
            carried.filter { it.look.text !== old }.forEach { all += Piece(it.look, it.box, it.from, it.seen, Piece.Way.Goes, it.start, it.end, it.hangs) }
            return all
        }

        private fun shift(olds: Letters, news: Letters, at: Int, head: Int, by: Int) = news.box(if (at < head) at else at + by).left - olds.box(at).left
    }

    /** Where each letter from [first] until [last] of a look is, counted from the lower edge of the field. */
    private class Letters(private val look: Look, private val first: Int, last: Int) {
        private val boxes = FloatArray((last - first).coerceAtLeast(0) * 4).also { if (last > first) look.text.multiParagraph.fillBoundingBoxes(TextRange(first, last), it, 0) }
        private val lines = IntArray((last - first).coerceAtLeast(0)).also { lines ->
            var line = if (last > first) look.text.getLineForOffset(first) else 0
            for (at in lines.indices) { while (line < look.text.lineCount - 1 && first + at >= look.text.getLineEnd(line)) line++; lines[at] = line }
        }
        val mixed = (first until last).let { all -> all.any { look.text.getBidiRunDirection(it) != look.text.getParagraphDirection(it) } }

        fun line(at: Int): Int = lines[at - first]
        fun box(at: Int): Rect = ((at - first) * 4).let { Rect(boxes[it] + look.aside, look.up(look.text.getLineTop(line(at))), boxes[it + 2] + look.aside, look.up(look.text.getLineBottom(line(at)))) }
        fun box(start: Int, end: Int): Rect = (start until end).map(::box).filter { it.width > 0f }.ifEmpty { listOf(box(start)) }.reduce { a, b -> Rect(min(a.left, b.left), min(a.top, b.top), max(a.right, b.right), max(a.bottom, b.bottom)) }
    }
}
