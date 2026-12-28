package dev.mako.vita.code.ui

import android.content.ClipData
import android.text.TextUtils
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.util.fastFirstOrNull
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.theme.MonoFont
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.protocol.MdSpan
import io.ratex.RaTeXRenderer
import java.lang.ref.WeakReference

/** Shows nothing and keeps the mark of a site on the line of its link. */
private const val Invisible = "\u2060"

/** The words somebody selected as they were written, without what only keeps a mark in its place. */
fun selectedWords(text: String): String = text.replace(Invisible, "")

/** Where a selection of such words is copied to. */
@Composable
fun rememberWordsClipboard(): Clipboard {
    val usual = LocalClipboard.current
    return remember(usual) {
        object : Clipboard by usual {
            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                val text = clipEntry?.clipData?.getItemAt(0)?.text
                usual.setClipEntry(if (text == null || Invisible !in text) clipEntry else ClipEntry(ClipData.newPlainText(clipEntry.clipData.description.label, TextUtils.replace(text, arrayOf(Invisible), arrayOf("")))))
            }
        }
    }
}

/** Text inside a block and where it stands in the block's plain text. */
internal class WordsAccess(
    val marks: List<MdMark> = emptyList(),
    val live: Boolean = false,
    /** The color behind the text, for words that fade in. */
    val ground: Color = Color.Unspecified,
    val onTap: ((offset: Int) -> Unit)? = null,
    /** What a link takes a finger from that comes down on it. */
    val claim: Claim? = null,
    val onTextLayout: ((TextLayoutResult) -> Unit)? = null,
)

/** Something drawn into a gap that the text leaves for it. */
private sealed interface Inset {
    class Chip(val chip: MdChip, val icon: Path?, val label: TextLayoutResult, val color: Color) : Inset
    class Site(val mark: Path) : Inset
    class Math(val renderer: RaTeXRenderer) : Inset
}

private class LinkRange(val start: Int, val end: Int, val link: String)

/** A text ready to lay out, with what is drawn around and into it. */
internal class Words private constructor(
    val text: AnnotatedString,
    val inline: Map<String, InlineTextContent>,
    private val insets: List<Inset>,
    private val links: List<LinkRange>,
    private val code: List<IntRange>,
    /** Where characters stand in the layout that the plain text does not have. */
    private val added: IntArray,
) {
    val hasFormula = insets.any { it is Inset.Math }
    val hasLinks get() = links.isNotEmpty()
    val hasBackdrop get() = hasLinks || insets.isNotEmpty() || code.isNotEmpty()

    /** From a place in the plain text to one in the layout. */
    fun toLayout(offset: Int): Int {
        var at = offset
        for (place in added) if (place <= at) at++ else break
        return at.coerceIn(0, text.length)
    }

    fun toPlain(offset: Int): Int = offset - added.count { it < offset }

    fun linkAt(layout: TextLayoutResult, at: Offset, slack: Float): Int = links.indexOfFirst { link ->
        var hit = false
        layout.boxes(link.start, link.end) { if (it.inflate(slack).contains(at)) hit = true }
        hit
    }

    fun link(index: Int): String = links[index].link

    fun DrawScope.behind(layout: TextLayoutResult, colors: VitaColors, pressed: Int) {
        for (range in code) layout.boxes(range.first, range.last + 1) { box(it, colors.lifted, 7.dp.toPx(), 2.dp.toPx(), -1.dp.toPx()) }
        links.getOrNull(pressed)?.let { link -> layout.boxes(link.start, link.end) { box(it, colors.iris.copy(alpha = 0.16f), 6.dp.toPx(), 3.dp.toPx(), 0f) } }
        val rects = layout.placeholderRects
        insets.forEachIndexed { index, inset ->
            val rect = rects.getOrNull(index) ?: return@forEachIndexed
            when (inset) {
                is Inset.Chip -> chip(inset, rect, colors)
                is Inset.Site -> {
                    val side = rect.width - 4.dp.toPx()
                    translate(rect.left, rect.center.y - side / 2) { scale(side / 24f, Offset.Zero) { drawPath(inset.mark, colors.muted) } }
                }
                is Inset.Math -> {
                    // The gap is centered on the line. The formula has to stand on the text's own line.
                    val line = layout.getLineForVerticalPosition(rect.center.y)
                    translate(rect.left, layout.getLineBaseline(line) - inset.renderer.heightPx) { drawIntoCanvas { inset.renderer.draw(it.nativeCanvas) } }
                }
            }
        }
    }

    private fun DrawScope.chip(inset: Inset.Chip, rect: Rect, colors: VitaColors) {
        drawRoundRect(colors.lifted, Offset(rect.left + 1.dp.toPx(), rect.top), rect.size.copy(width = rect.width - 2.dp.toPx()), CornerRadius(rect.height * 0.32f))
        var left = rect.left + ChipPad.toPx()
        if (inset.icon != null) {
            val side = rect.height * 0.64f
            translate(left, rect.center.y - side / 2) {
                scale(side / 24f, Offset.Zero) { drawPath(inset.icon, inset.color, style = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
            }
            left += side + ChipGap.toPx()
        }
        drawText(inset.label, colors.ink, Offset(left, rect.center.y - inset.label.size.height / 2f))
    }

    class Look(
        val colors: VitaColors,
        val style: TextStyle,
        val mono: FontFamily,
        val density: Density,
        /** Only needed when there are chips. */
        val measurer: TextMeasurer?,
        /** The widest a chip may be, in pixels. */
        val widest: Float,
        val host: MarkdownHost,
        val open: (String) -> Unit,
    )

    companion object {
        private val ChipPad = 7.dp
        private val ChipGap = 4.dp
        /** A run of words with one link, as [spans] from [from] until [to]. */
        class Run(val spans: List<MdSpan>, val link: String?, val chip: MdChip?)

        /** Groups spans by their link and asks the host what each link is. Runs while composing. */
        fun runs(spans: List<MdSpan>, host: MarkdownHost): List<Run> {
            val runs = ArrayList<Run>()
            var at = 0
            while (at < spans.size) {
                val link = spans[at].link
                var end = at + 1
                if (link != null) {
                    while (end < spans.size && spans[end].link == link) end++
                    val group = spans.subList(at, end)
                    val chip = if (link.isEmpty() || group.any { it.math || it.image != null }) null else host.chip(link, group.joinToString("") { it.text })
                    runs += Run(group, link, chip)
                } else {
                    val span = spans[at]
                    val mentions = if (span.code || span.math || span.note || span.image != null) null else host.mentions
                    var from = 0
                    mentions?.findAll(span.text)?.forEach { found ->
                        if (found.value.isEmpty()) return@forEach
                        val chip = host.chip(found.value, found.value) ?: return@forEach
                        if (found.range.first > from) runs += Run(listOf(span.copy(text = span.text.substring(from, found.range.first))), null, null)
                        runs += Run(listOf(span.copy(text = found.value)), found.value, chip)
                        from = found.range.last + 1
                    }
                    if (from < span.text.length || span.image != null) runs += Run(listOf(if (from == 0) span else span.copy(text = span.text.substring(from))), null, null)
                }
                at = end
            }
            return runs
        }

        fun of(runs: List<Run>, formulas: Map<MdSpan, Formula?>, look: Look): Words {
            val open = look.open
            val colors = look.colors
            val insets = ArrayList<Inset>()
            val inline = HashMap<String, InlineTextContent>()
            val links = ArrayList<LinkRange>()
            val code = ArrayList<IntRange>()
            val added = ArrayList<Int>()
            val fontSize = with(look.density) { look.style.fontSize.toPx() }
            val text = buildAnnotatedString {
                fun gap(inset: Inset, width: Float, height: Float, words: String) {
                    val id = "i${insets.size}"
                    insets += inset
                    if (words.isEmpty()) added += length
                    inline[id] = with(look.density) { InlineTextContent(Placeholder(width.toSp(), height.toSp(), PlaceholderVerticalAlign.TextCenter)) {} }
                    appendInlineContent(id, words.ifEmpty { Invisible })
                }

                fun chip(chip: MdChip, words: String) {
                    val height = fontSize * 1.42f
                    val icon = chip.icon?.let(::iconPath)
                    val sides = with(look.density) { ChipPad.toPx() * 2 + if (icon != null) height * 0.64f + ChipGap.toPx() else 0f }
                    val label = look.measurer!!.measure(
                        chip.label, look.style.copy(fontSize = look.style.fontSize * 0.9f, fontWeight = FontWeight(500), color = colors.ink), TextOverflow.Ellipsis, softWrap = false, maxLines = 1,
                        constraints = androidx.compose.ui.unit.Constraints(maxWidth = (look.widest - sides).toInt().coerceAtLeast(1)),
                    )
                    val tint = if (chip.tint == Color.Unspecified) colors.muted else chip.tint
                    gap(Inset.Chip(chip, icon, label, tint), sides + label.size.width, height, words)
                }

                fun span(span: MdSpan, linked: Boolean) {
                    val formula = if (span.math) formulas[span]?.layout else null
                    when {
                        formula != null -> {
                            val renderer = Formulas.renderer(formula, fontSize * Formulas.Scale)
                            val middle = fontSize * 0.3f
                            val height = 2 * maxOf(renderer.heightPx - middle, renderer.depthPx + middle)
                            gap(Inset.Math(renderer), renderer.widthPx + 2f, height, span.text)
                        }
                        span.image != null -> chip(MdChip(span.text.ifEmpty { say(R.string.core_text_image) }, Icons.Image), span.text)
                        else -> {
                            val start = length
                            withStyle(spanStyle(span, linked, colors, look.mono)) { append(span.text) }
                            if (span.code) code += start until length
                        }
                    }
                }
                for (run in runs) {
                    val link = run.link
                    val opens = link != null && (link.isEmpty() || run.chip != null || look.host.opens(link))
                    if (link == null || !opens) {
                        run.spans.forEach { span(it, false) }
                        continue
                    }
                    val start = length
                    val body = {
                        if (run.chip != null) {
                            chip(run.chip, run.spans.joinToString("") { it.text })
                        } else {
                            SiteIcons.of(link)?.let { gap(Inset.Site(iconPath(it)), fontSize * 0.94f + with(look.density) { 4.dp.toPx() }, fontSize * 1.1f, "") }
                            run.spans.forEach { span(it, true) }
                        }
                    }
                    if (link.isEmpty()) body() else withLink(LinkAnnotation.Clickable(link) { open(link) }) { body() }
                    if (link.isNotEmpty()) links += LinkRange(start, length, link)
                }
            }
            return Words(text, inline, insets, links, code, added.toIntArray())
        }

        /** Text without links, such as code. */
        fun of(text: AnnotatedString) = Words(text, emptyMap(), emptyList(), emptyList(), emptyList(), IntArray(0))

        private val paths = HashMap<String, Path>()

        private fun iconPath(path: String): Path = paths.getOrPut(path) { PathParser().parsePathString(path).toPath() }
    }
}

private fun spanStyle(span: MdSpan, linked: Boolean, colors: VitaColors, mono: FontFamily) = SpanStyle(
    color = if (linked) colors.iris else if (span.note || span.math) colors.muted else Color.Unspecified,
    fontWeight = if (span.bold) FontWeight(650) else null,
    fontStyle = if (span.italic) FontStyle.Italic else null,
    textDecoration = if (span.strike) TextDecoration.LineThrough else null,
    fontFamily = if (span.code || span.math) mono else null,
    fontSize = if (span.code || span.math) 0.88.em else if (span.note) 0.72.em else TextUnit.Unspecified,
    baselineShift = if (span.note) BaselineShift(0.36f) else null,
)

/** The words of [spans] in their styles, for places that show no chips and handle no taps. */
fun styled(spans: List<MdSpan>, colors: VitaColors): AnnotatedString = buildAnnotatedString {
    for (span in spans) {
        val link = span.link
        val style = spanStyle(span, link != null, colors, MonoFont).let { if (span.code) it.copy(background = colors.lifted) else it }
        if (link != null && (link.startsWith("http://") || link.startsWith("https://"))) {
            withLink(LinkAnnotation.Url(link)) { withStyle(style) { append(span.text) } }
        } else {
            withStyle(style) { append(span.text) }
        }
    }
}

/** Calls [each] with a box for every line of the characters [start] until [end]. */
internal inline fun TextLayoutResult.boxes(start: Int, end: Int, each: (Rect) -> Unit) {
    val length = layoutInput.text.length
    val from = start.coerceIn(0, length)
    val to = end.coerceIn(from, length)
    if (from == to || lineCount == 0) return
    val first = getLineForOffset(from)
    // The end belongs to the line of the last character, not to the start of the next one.
    val last = getLineForOffset(to - 1)
    for (line in first..last) {
        val a = if (line == first) getHorizontalPosition(from, true) else getLineLeft(line)
        val b = if (line == last && to < getLineEnd(line)) getHorizontalPosition(to, true) else if (line == first && line != last || line == last) lineSide(line, a) else getLineRight(line)
        if (a != b) each(Rect(minOf(a, b), getLineTop(line), maxOf(a, b), getLineBottom(line)))
    }
}

/** The end of a line in reading direction. */
@PublishedApi
internal fun TextLayoutResult.lineSide(line: Int, from: Float): Float =
    if (getParagraphDirection(getLineStart(line)) == androidx.compose.ui.text.style.ResolvedTextDirection.Rtl) getLineLeft(line).coerceAtMost(from) else getLineRight(line).coerceAtLeast(from)

private fun DrawScope.box(rect: Rect, color: Color, radius: Float, wider: Float, taller: Float) =
    drawRoundRect(color, Offset(rect.left - wider, rect.top - taller), androidx.compose.ui.geometry.Size(rect.width + wider * 2, rect.height + taller * 2), CornerRadius(radius))

/** The words of a paragraph, heading or cell. [from] is where they start in the block's plain text. */
@Composable
internal fun MarkdownWords(spans: List<MdSpan>, style: TextStyle, modifier: Modifier = Modifier, access: WordsAccess, from: Int = 0) {
    val colors = Vita.colors
    val host = LocalMarkdown.current
    val runs = Words.runs(spans, host)
    val actions = if (runs.any { it.link != null }) rememberLinkActions() else null
    // Build plain words cheaply but keep the same text surface for selection and streaming.
    val plain = spans.singleOrNull()
    val words = if (actions == null && plain != null && plain == MdSpan(plain.text)) {
        remember(plain.text) { Words.of(AnnotatedString(plain.text)) }
    } else {
        val density = LocalDensity.current
        val widest = LocalWindowInfo.current.containerSize.width - with(density) { 72.dp.toPx() }
        val mono = Vita.type.code.fontFamily ?: MonoFont
        val measurer = if (runs.any { run -> run.chip != null || run.spans.any { it.image != null } }) rememberTextMeasurer(4) else null
        val formulas = rememberFormulas(spans, colors.ink.toArgb())
        // Chips are equal while their titles are, so the text is made again only when one changes.
        val chips = runs.map { it.chip }
        remember(spans, chips, formulas, style, colors, density, widest, host, actions) {
            // Compose keeps every link an accessibility service was told of as long as the window lives, so none may hold its page.
            val held = WeakReference(actions)
            Words.of(runs, formulas, Words.Look(colors, style, mono, density, measurer, widest, host) { held.get()?.open?.invoke(it) })
        }
    }
    val shown = if (words.hasFormula) style.copy(lineHeightStyle = Roomy) else style
    TextSurface(words, shown, modifier, access, from, actions)
}

/** Lines with a tall formula grow instead of cutting it. */
private val Roomy = LineHeightStyle(LineHeightStyle.Alignment.Proportional, LineHeightStyle.Trim.None, LineHeightStyle.Mode.Minimum)

@Composable
private fun rememberFormulas(spans: List<MdSpan>, color: Int): Map<MdSpan, Formula?> {
    if (spans.none { it.math }) return emptyMap()
    val context = LocalContext.current
    val wanted = remember(spans) { spans.filter { it.math } }
    fun now() = wanted.associateWith { Formulas.kept(it.text, it.display, color) }
    var formulas by remember(wanted, color) { mutableStateOf(now()) }
    LaunchedEffect(wanted, color) {
        if (formulas.values.all { it != null }) return@LaunchedEffect
        wanted.forEach { Formulas.load(context, it.text, it.display, color) }
        formulas = now()
    }
    return formulas
}

/**
 * Compose gives every link a touch area of 48 dp, which covers the words above and below it, opens for a long press too
 * and comes before selecting. In a text only what can be seen of a link is the link, and [answers] adds a little to it.
 */
@Composable
private fun exactTouch(): ViewConfiguration {
    val usual = LocalViewConfiguration.current
    return remember(usual) {
        object : ViewConfiguration by usual {
            override val minimumTouchTargetSize get() = DpSize.Zero
        }
    }
}

/** Selectable text with marks and chips behind it, new words fading in over it, and links that answer. */
@Composable
internal fun TextSurface(words: Words, style: TextStyle, modifier: Modifier, access: WordsAccess, from: Int, actions: LinkActions?, softWrap: Boolean = true) {
    val colors = Vita.colors
    // Set while laying out and read only while drawing, so a new layout composes nothing.
    var layout by remember { mutableStateOf<TextLayoutResult?>(null, neverEqualPolicy()) }
    var pressed by remember { mutableIntStateOf(-1) }
    val arrival = rememberArrival(access.live) { layout?.layoutInput?.text?.text }
    val current = rememberUpdatedState(words)
    val now = rememberUpdatedState(access)
    val ground = if (access.ground == Color.Unspecified) colors.ground else access.ground
    var surface = modifier
    if (words.hasLinks && actions != null || access.onTap != null) surface = surface.answers(current, now, { layout }, from, actions) { pressed = it; if (it >= 0) now.value.claim?.taken = true }
    CompositionLocalProvider(LocalViewConfiguration provides exactTouch()) {
        // Only the veil changes between arrivals. Reuse the text drawing while it fades in.
        // Skip table cells, which share a touch claim. A large table can contain hundreds of them.
        val textLayer = if (access.live && access.claim == null) Modifier.graphicsLayer() else Modifier
        BasicText(
            words.text,
            if (!words.hasBackdrop && !access.live && access.marks.isEmpty()) surface else surface.drawWithContent {
                val result = layout
                // For a moment after the text changed there is still the layout of the old one.
                val fits = result != null && result.layoutInput.text.length == words.text.length
                if (fits) {
                    for (mark in access.marks) if (mark.kind != MdMarkKind.Reading) mark(words, result, mark, from, colors)
                    with(words) { behind(result, colors, pressed) }
                }
                drawContent()
                if (fits && access.live && arrival != null) with(arrival) { veil(result, ground) }
            }.then(textLayer),
            style,
            onTextLayout = {
                layout = it
                arrival?.laidOut(it.layoutInput.text.text, now.value.live)
                now.value.onTextLayout?.invoke(it)
            },
            softWrap = softWrap,
            inlineContent = words.inline,
        )
    }
}

private fun DrawScope.mark(words: Words, layout: TextLayoutResult, mark: MdMark, from: Int, colors: VitaColors) {
    val length = words.toPlain(words.text.length)
    val start = (mark.start - from).coerceIn(0, length)
    val end = (mark.end - from).coerceIn(0, length)
    if (start == end) return
    val color = when (mark.kind) {
        MdMarkKind.Found -> colors.ink.copy(alpha = 0.14f)
        MdMarkKind.FoundActive -> colors.iris.copy(alpha = 0.42f)
        else -> colors.iris.copy(alpha = 0.26f)
    }
    layout.boxes(words.toLayout(start), words.toLayout(end)) { box(it, color, 5.dp.toPx(), 1.5.dp.toPx(), -1.dp.toPx()) }
}

/**
 * Taps and long presses on links, and taps on words. A finger that comes down on a link belongs to
 * the link, so selecting starts only next to one. Scrolling still gets every movement.
 */
@Composable
private fun Modifier.answers(
    words: State<Words>,
    access: State<WordsAccess>,
    layout: () -> TextLayoutResult?,
    from: Int,
    actions: LinkActions?,
    press: (Int) -> Unit,
): Modifier {
    val view = LocalView.current
    return pointerInput(actions, from) {
        val slack = 5.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val result = layout() ?: return@awaitEachGesture
            val link = if (actions == null) -1 else words.value.linkAt(result, down.position, slack)
            if (link == -1) {
                val tap = access.value.onTap ?: return@awaitEachGesture
                if (lifted(down.id, down.position, consume = false) == true) tap(from + words.value.toPlain(result.getOffsetForPosition(down.position)))
                return@awaitEachGesture
            }
            val target = words.value.link(link)
            down.consume()
            press(link)
            val up = lifted(down.id, down.position, consume = true)
            press(-1)
            if (up == true) {
                actions!!.open(target)
            } else if (up == null) {
                Haptics.lift(view)
                actions!!.menu(target)
                swallow()
            }
        }
    }
}

/** True when the finger went up where it came down, false when it moved on or Android took it for a gesture of its own, null when it stayed for a long press. */
internal suspend fun AwaitPointerEventScope.lifted(id: PointerId, start: Offset, consume: Boolean): Boolean? = try {
    withTimeout(viewConfiguration.longPressTimeoutMillis) {
        var result: Boolean? = null
        while (result == null) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.fastFirstOrNull { it.id == id }
            if (change == null || change.isConsumed || event.changes.size > 1 || (change.position - start).getDistance() > viewConfiguration.touchSlop) {
                result = false
            } else if (change.changedToUpIgnoreConsumed()) {
                if (consume) change.consume()
                result = true
            }
        }
        result
    }
} catch (_: PointerEventTimeoutCancellationException) {
    null
}

/** Keeps the rest of a gesture from everyone else. */
internal suspend fun AwaitPointerEventScope.swallow() {
    do {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        event.changes.forEach { it.consume() }
    } while (event.changes.any { it.pressed })
}
