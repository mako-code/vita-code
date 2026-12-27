package dev.mako.vita.code.ui.kit

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.motion.Streams
import dev.mako.vita.code.ui.motion.drifts
import dev.mako.vita.code.ui.motion.uncovered
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Short words or a number that change letter by letter, each on a roll of its own. [up] is the direction of
 * the change, and without it a larger value rolls up. While the width changes the words stay at [align]. A [clock]
 * that counts by itself moves with everything else that goes on without an end. It has [room] for the widest of these
 * texts from the start, so what stands beside it is not measured anew with every figure that comes. [on] is the one color
 * behind it, if there is nothing else.
 */
@Composable
fun Figures(text: String, style: TextStyle, modifier: Modifier = Modifier, up: Boolean? = null, color: Color = Vita.colors.ink, align: Alignment.Horizontal = Alignment.End, clock: Boolean = false, room: List<String> = emptyList(), on: Color? = null) {
    val measurer = rememberTextMeasurer(24)
    val density = LocalDensity.current
    val rolls = remember(measurer, style, density) { Rolls(measurer, style) }
    // Laid out for the new text at once. Only the drawing takes its time.
    val least = remember(rolls, room) { room.maxOfOrNull { rolls.sizeOf(it).width } ?: 0 }
    val size = remember(rolls, text, least) { rolls.sizeOf(text).let { IntSize(maxOf(it.width, least), it.height) } }
    // Whoever comes back to a clock sees what it shows by now, and not how it got there.
    val seen = !clock || LocalTabShown.current && uncovered()
    val before = remember { booleanArrayOf(seen) }
    SideEffect {
        rolls.show(text, up, seen && before[0])
        before[0] = seen
    }
    LaunchedEffect(rolls, text) { frames(clock, rolls::step) }
    Spacer(
        modifier.semantics { this.text = AnnotatedString(text) }.layout { measurable, constraints ->
            val width = size.width.coerceIn(constraints.minWidth, constraints.maxWidth)
            val placed = measurable.measure(Constraints.fixed(width, size.height))
            layout(width, size.height, mapOf(FirstBaseline to rolls.baseline, LastBaseline to rolls.baseline)) { placed.place(0, 0) }
        }.then(if (clock) Modifier.graphicsLayer().drifts(Streams, on ?: Color.Unspecified, 2, mark = { rolls.changes }, runs = { seen }, whole = { on != null }) { rolls.draw(this, color, align) } else Modifier.drawBehind { rolls.draw(this, color, align) }),
    )
}

/**
 * Words with a number in them, of which only that rolls when it changes. The words are laid out as any others, and the last
 * number in [text] is drawn in its place among them.
 */
@Composable
fun NumberedText(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = Vita.colors.ink, maxLines: Int = Int.MAX_VALUE) {
    val end = text.indexOfLast(Char::isDigit) + 1
    if (end == 0) return Text(text, style, modifier, color, maxLines)
    val start = text.take(end).indexOfLast { !it.isDigit() } + 1
    val words = remember(text, start, end) { buildAnnotatedString { append(text); addStyle(SpanStyle(color = Color.Transparent), start, end) } }
    val laid = remember { arrayOfNulls<TextLayoutResult>(1) }
    Layout({
        BasicText(words, style = style.copy(color = color), onTextLayout = { laid[0] = it }, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        Figures(text.substring(start, end), style, Modifier.clearAndSetSemantics { }, color = color, align = Alignment.Start)
    }, modifier) { (all, number), constraints ->
        val around = all.measure(constraints)
        val figure = number.measure(Constraints())
        layout(around.width, around.height, mapOf(FirstBaseline to around[FirstBaseline], LastBaseline to around[LastBaseline])) {
            around.place(0, 0)
            val at = laid[0]?.takeIf { it.layoutInput.text.length >= end } ?: return@layout
            val line = at.getLineForOffset(start)
            if (start >= at.getLineEnd(line, visibleEnd = true)) return@layout
            val left = minOf(at.getBoundingBox(start).left, at.getBoundingBox(end - 1).left)
            figure.place(left.roundToInt(), (at.getLineBaseline(line) - figure[FirstBaseline]).roundToInt())
        }
    }
}

/** Every place of the text is a roll of letters, and shows the one its position stands at. */
private class Rolls(private val measurer: TextMeasurer, private val style: TextStyle) {
    private class Roll(first: String) {
        val letters = HashMap<Int, String>().apply { put(0, first) }
        var aim = 0
        val at = Follow()
        val now get() = letters[aim].orEmpty()

        fun to(letter: String, up: Boolean) {
            aim += if (up) 1 else -1
            letters[aim] = letter
        }
    }

    private val made = HashMap<String, TextLayoutResult>()
    private var rolls by mutableStateOf(emptyList<Roll>())
    private var shown: String? = null

    private fun of(letter: String) = made.getOrPut(letter) { measurer.measure(letter, style, maxLines = 1, softWrap = false) }
    private fun wide(letter: String) = if (letter.isEmpty()) 0f else of(letter).size.width.toFloat()
    val baseline: Int = of("0").firstBaseline.roundToInt()

    fun sizeOf(text: String) = IntSize(letters(text).sumOf { wide(it).toDouble() }.roundToInt(), of("0").size.height)

    fun show(text: String, up: Boolean?, rolling: Boolean) {
        val before = shown
        if (text == before) return
        shown = text
        val next = letters(text)
        if (before == null || !rolling) {
            rolls = next.map(::Roll)
            changes++
            return
        }
        val rises = up ?: if (text.length != before.length) text.length > before.length else text > before
        // Places count from the end of a number and from the start of a word.
        val byEnd = text.any(Char::isDigit) || before.any(Char::isDigit)
        val now = rolls.filter { it.now.isNotEmpty() || abs(it.at.at - it.aim) > 0.02f }
        val size = maxOf(now.size, next.size)
        rolls = List(size) { place ->
            val old = now.getOrNull(if (byEnd) place - (size - now.size) else place) ?: Roll("")
            val new = next.getOrNull(if (byEnd) place - (size - next.size) else place).orEmpty()
            old.also { if (it.now != new) it.to(new, rises) }
        }
    }

    /** Goes up with every step. */
    var changes = 0
        private set

    fun step(seconds: Float): Boolean {
        changes++
        var still = true
        for (index in rolls.indices) {
            val roll = rolls[index]
            if (!roll.at.step(roll.aim.toFloat(), 26f, seconds, 0.004f)) still = false
        }
        if (still) rolls.forEach { roll -> roll.now.let { roll.letters.clear(); roll.letters[roll.aim] = it } }
        return still
    }

    private val layer = Paint()
    private val mask = Paint().apply { blendMode = BlendMode.DstIn }
    private var masked = 0f

    /** What rolls stays in the line of the text, and fades where it comes in and goes out. */
    fun draw(scope: DrawScope, color: Color, align: Alignment.Horizontal) = with(scope) {
        var width = 0f
        var moves = 0f
        for (index in rolls.indices) {
            width += width(rolls[index])
            moves = maxOf(moves, abs(rolls[index].at.at - rolls[index].aim))
        }
        var x = align.align(0, 1_000, LayoutDirection.Ltr) / 1_000f
        if (layoutDirection == LayoutDirection.Rtl && x != 0.5f) x = 1f - x
        x *= size.width - width
        if (moves < 0.004f) return@with letters(color, x)
        val high = size.height
        if (masked != high) {
            masked = high
            LinearGradientShader(Offset.Zero, Offset(0f, high), listOf(Color.Transparent, Color.Black, Color.Black, Color.Transparent), listOf(0f, Fade, 1f - Fade, 1f)).let { mask.shader = it }
        }
        val left = minOf(0f, x) - 1f
        val right = maxOf(size.width, x + width) + 1f
        // Near its end the fade draws back beyond the line, so letters that reach far down do not jump when it goes.
        val away = high * Fade * (1f - moves * 4f).coerceIn(0f, 1f)
        val canvas = drawContext.canvas
        canvas.saveLayer(Rect(left, 0f, right, high), layer)
        letters(color, x)
        canvas.save()
        canvas.translate(0f, -away)
        canvas.scale(1f, 1f + away * 2f / high)
        canvas.drawRect(left, 0f, right, high, mask)
        canvas.restore()
        canvas.restore()
    }

    private fun DrawScope.letters(color: Color, from: Float) {
        var x = from
        for (index in rolls.indices) {
            val roll = rolls[index]
            val at = roll.at.at
            val wide = width(roll)
            for (letter in floor(at).toInt()..ceil(at).toInt()) {
                val words = roll.letters[letter]
                if (words.isNullOrEmpty()) continue
                val made = of(words)
                val away = letter - at
                drawText(made, color, Offset(x + (wide - made.size.width) / 2, away * made.size.height * 0.62f), alpha = 1f - abs(away))
            }
            x += wide
        }
    }

    private fun width(roll: Roll): Float {
        val low = floor(roll.at.at)
        val from = wide(roll.letters[low.toInt()].orEmpty())
        return from + (wide(roll.letters[ceil(roll.at.at).toInt()].orEmpty()) - from) * (roll.at.at - low)
    }
}

/** The part of the line's height in which rolling letters come and go. */
private const val Fade = 0.2f

/** Letters that join each other are one piece, all others roll on their own. */
private fun letters(text: String): List<String> =
    if (text.any { it.code in 0x0590..0x1FFF || it.isSurrogate() || it.code in 0x0300..0x036F }) listOf(text) else text.map(Char::toString)
