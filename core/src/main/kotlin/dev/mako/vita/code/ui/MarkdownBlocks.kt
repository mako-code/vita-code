package dev.mako.vita.code.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.util.fastForEachIndexed
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.code.ui.theme.VitaType
import dev.mako.vita.protocol.MdAlert
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdContainer
import dev.mako.vita.protocol.MdGap
import dev.mako.vita.protocol.MdMarker

/** One block of a parsed text. The space above it is part of it, so blocks stand directly below one another. */
@Composable
fun MarkdownBlock(block: MdBlock, modifier: Modifier = Modifier) =
    MarkdownBlock(block, modifier, emptyList(), live = false)

/**
 * @param marks ranges of [MdBlock.plainText] to mark. They are drawn behind the words and move nothing.
 * @param live whether this is the last block of a text that is still arriving, whose new words fade in.
 * @param ground the color behind the text, which new words come out of.
 * @param onTap gets the place in the plain text of a tap that hit no link. Not for blocks without words.
 * @param lead whether these are the opening words of a long text, a little larger than the rest.
 * @param onTextLayout gets the layout of a block that is a single text: a paragraph, heading or code.
 */
@Composable
fun MarkdownBlock(
    block: MdBlock,
    modifier: Modifier,
    marks: List<MdMark>,
    live: Boolean = false,
    ground: Color = Color.Unspecified,
    onTap: ((offset: Int) -> Unit)? = null,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    lead: Boolean = false,
) {
    if (!MarkdownFolds.shows(block)) return
    val access = WordsAccess(marks, live, ground, onTap, onTextLayout = onTextLayout)
    val direction = if (block.place.rtl) LayoutDirection.Rtl else LocalLayoutDirection.current
    if (direction == LocalLayoutDirection.current) {
        Placed(block, modifier, access, lead)
    } else {
        CompositionLocalProvider(LocalLayoutDirection provides direction) { Placed(block, modifier, access, lead) }
    }
}

@Composable
private fun Placed(block: MdBlock, modifier: Modifier, access: WordsAccess, lead: Boolean) {
    val read = if (access.marks.any { it.kind == MdMarkKind.Reading }) Vita.colors.iris.copy(alpha = 0.1f) else Color.Unspecified
    Contained(block, read, modifier) { Content(block, access, lead) }
}

@Composable
private fun Content(block: MdBlock, access: WordsAccess, lead: Boolean) {
    val colors = Vita.colors
    val type = Vita.type
    val direction = if (block.place.rtl) TextDirection.Rtl else TextDirection.Ltr
    when (block) {
        is MdBlock.Paragraph -> {
            val quiet = block.place.containers.any { it is MdContainer.Quote && it.alert == null || it is MdContainer.Footnote || it is MdContainer.Item && (it.marker as? MdMarker.Task)?.checked == true }
            val body = if (lead) type.body.copy(fontSize = type.body.fontSize * 1.0625f, lineHeight = type.body.fontSize * 1.6875f) else type.body
            MarkdownWords(block.text, body.copy(color = if (quiet) colors.muted else colors.ink, textDirection = direction), Modifier.fillMaxWidth(), access)
        }
        is MdBlock.Heading -> MarkdownWords(
            block.text, headingStyle(type, block.level).copy(color = if (block.level == 6) colors.muted else colors.ink, textDirection = direction),
            Modifier.fillMaxWidth().semantics { heading() }, access,
        )
        is MdBlock.AlertTitle -> AlertTitle(block.alert)
        is MdBlock.Fold -> FoldHead(block)
        is MdBlock.Code -> CodeBlock(block, access)
        is MdBlock.Diagram -> DiagramBlock(block)
        is MdBlock.Math -> MathBlock(block, Modifier)
        is MdBlock.Table -> TableBlock(block, access)
        is MdBlock.Media -> MediaBlock(block)
        is MdBlock.Rule -> Spacer(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
    }
}

/** Sizes follow the body, so headings keep their proportions at any text size. */
private fun headingStyle(type: VitaType, level: Int): TextStyle {
    val (size, line) = when (level) {
        1 -> 1.4375f to 1.875f
        2 -> 1.3125f to 1.75f
        3 -> 1.125f to 1.5625f
        else -> 1f to 1.5f
    }
    val body = type.body.fontSize
    return type.title.copy(fontSize = body * size, lineHeight = body * line, fontWeight = FontWeight(600), letterSpacing = body * (if (level <= 2) -0.02f else -0.01f))
}

private fun space(gap: MdGap): Dp = when (gap) {
    MdGap.None, MdGap.Joined -> 0.dp
    MdGap.Tight -> 7.dp
    MdGap.Paragraph -> 14.dp
    MdGap.Block -> 16.dp
    MdGap.AfterHeading -> 8.dp
    MdGap.Section -> 32.dp
    MdGap.Subsection -> 24.dp
}

private val QuoteIndent = 16.dp

/** Indents grow with the text, up to where they would take too much of a narrow screen. */
@Composable
private fun textScale(): Float = (LocalDensity.current.fontScale * Vita.appearance.scale).coerceIn(0.8f, 1.6f)

private fun indent(container: MdContainer, scale: Float): Dp = when (container) {
    is MdContainer.Quote -> QuoteIndent
    is MdContainer.Item -> (if (container.chars <= 1) 22 else if (container.chars <= 3) 32 else 14 + container.chars * 8).dp * scale
    is MdContainer.Footnote -> 28.dp * scale
    is MdContainer.Fold -> 0.dp
}

/** The bars and markers a block sits behind. Bars run through the gap when the block above has them too. */
@Composable
private fun Contained(block: MdBlock, read: Color, modifier: Modifier, content: @Composable () -> Unit) {
    val colors = Vita.colors
    val place = block.place
    val containers = place.containers
    // The head of a section has room of its own.
    val gap = if (block is MdBlock.Fold) minOf(space(place.gap), 4.dp) else space(place.gap)
    if (containers.isEmpty() || containers.all { it is MdContainer.Fold }) {
        Box(modifier.limited().padding(top = gap).reading(read)) { content() }
        return
    }
    val scale = textScale()
    val body = Vita.type.body
    val indents = containers.map { indent(it, scale) }
    val task = containers.firstNotNullOfOrNull { (it as? MdContainer.Item)?.marker as? MdMarker.Task }
    Layout(
        content = {
            Box(Modifier.reading(read), propagateMinConstraints = true) { content() }
            containers.forEach { container ->
                when (container) {
                    is MdContainer.Item -> when (val marker = container.marker) {
                        is MdMarker.Number -> DisableSelection { BasicText(marker.text, style = body.copy(color = colors.muted, fontFeatureSettings = "tnum")) }
                        is MdMarker.Bullet -> Bullet(marker.level)
                        is MdMarker.Task -> TaskBox(marker.checked)
                        null -> Spacer(Modifier)
                    }
                    is MdContainer.Footnote -> DisableSelection { BasicText(container.label.orEmpty(), style = Vita.type.small.copy(color = colors.muted, fontFeatureSettings = "tnum"), maxLines = 1) }
                    else -> Spacer(Modifier)
                }
            }
        },
        modifier = modifier.limited().drawBehind { bars(containers, indents, place.joined, gap.toPx(), colors) }
            .then(if (task != null) Modifier.semantics(mergeDescendants = true) { stateDescription = if (task.checked) say(R.string.core_text_done) else say(R.string.core_text_not_done) } else Modifier),
    ) { measurables, constraints ->
        val starts = IntArray(indents.size)
        var start = 0
        indents.fastForEachIndexed { index, indent ->
            starts[index] = start
            start += indent.roundToPx()
        }
        val top = gap.roundToPx()
        val inner = measurables[0].measure(constraints.offset(horizontal = -start).copy(minWidth = 0, minHeight = 0))
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val markers = measurables.subList(1, measurables.size).map { it.measure(loose) }
        // Markers stand on the first line of what they mark, or where that line would be.
        val firstLine = inner[FirstBaseline]
        val line = if (firstLine != androidx.compose.ui.layout.AlignmentLine.Unspecified) firstLine else (body.lineHeight.toPx() * 0.7f).toInt()
        val height = maxOf(inner.height, markers.maxOf { it.height })
        // Asked for its natural size, it has no limit to fill and is as wide as what it holds.
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else constraints.constrainWidth(start + inner.width)
        layout(width, constraints.constrainHeight(top + height)) {
            inner.placeRelative(start, top)
            markers.fastForEachIndexed { index, marker ->
                if (marker.width == 0) return@fastForEachIndexed
                val container = containers[index]
                val base = marker[FirstBaseline]
                val room = indents[index].roundToPx()
                val numbered = (container as? MdContainer.Item)?.marker.let { it is MdMarker.Number || it is MdMarker.Task }
                val x = starts[index] + if (numbered) room - 9.dp.roundToPx() - marker.width else if (container is MdContainer.Footnote) 0 else (room - marker.width) * 2 / 5
                // Drawn markers are centered on the height of small letters.
                val y = if (base != androidx.compose.ui.layout.AlignmentLine.Unspecified) line - base else line - (body.fontSize.toPx() * 0.3f).toInt() - marker.height / 2
                marker.placeRelative(x.coerceAtLeast(starts[index]), top + y)
            }
        }
    }
}

private fun DrawScope.bars(containers: List<MdContainer>, indents: List<Dp>, joined: Int, gap: Float, colors: VitaColors) {
    var start = 0f
    val width = 3.dp.toPx()
    containers.forEachIndexed { index, container ->
        if (container is MdContainer.Quote) {
            val top = if (index < joined) 0f else gap
            val left = if (layoutDirection == LayoutDirection.Rtl) size.width - start - width else start
            drawRect(container.alert?.let { alertColor(it, colors) } ?: colors.line, Offset(left, top), Size(width, size.height - top))
        }
        start += indents[index].toPx()
    }
}

private fun Modifier.reading(color: Color): Modifier = if (color == Color.Unspecified) this else drawBehind {
    val x = 8.dp.toPx()
    val y = 4.dp.toPx()
    drawRoundRect(color, Offset(-x, -y), Size(size.width + x * 2, size.height + y * 2), CornerRadius(12.dp.toPx()))
}

@Composable
private fun Bullet(level: Int) {
    // A list means nothing by itself, so its marks have no color.
    val color = Vita.colors.muted
    val side = 5.dp * textScale()
    Spacer(
        Modifier.size(side).drawBehind {
            when (level % 3) {
                0 -> drawCircle(color, size.minDimension / 2 * 0.92f)
                1 -> drawCircle(color, size.minDimension / 2 * 0.8f, style = Stroke(1.4.dp.toPx()))
                else -> drawRoundRect(color, Offset(0f, size.height * 0.36f), Size(size.width, size.height * 0.28f), CornerRadius(size.height * 0.14f))
            }
        },
    )
}

@Composable
private fun TaskBox(checked: Boolean) {
    val colors = Vita.colors
    Spacer(
        Modifier.size(17.dp * textScale()).drawBehind {
            val side = size.minDimension
            val radius = CornerRadius(side * 0.32f)
            if (!checked) {
                val stroke = 1.6.dp.toPx()
                drawRoundRect(colors.faint, Offset(stroke / 2, stroke / 2), Size(side - stroke, side - stroke), radius, style = Stroke(stroke))
            } else {
                drawRoundRect(colors.muted, cornerRadius = radius)
                val check = Path().apply {
                    moveTo(side * 0.27f, side * 0.52f)
                    lineTo(side * 0.44f, side * 0.68f)
                    lineTo(side * 0.74f, side * 0.34f)
                }
                drawPath(check, colors.ground, style = Stroke(side * 0.11f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        },
    )
}

// Callouts and sections

/** Only the bar and the name have a color. It says how much the text matters. */
private fun alertColor(alert: MdAlert, colors: VitaColors): Color = when (alert) {
    MdAlert.Note -> colors.iris
    MdAlert.Tip -> colors.mint
    MdAlert.Important -> colors.violet
    MdAlert.Warning -> colors.amber
    MdAlert.Caution -> colors.rose
}

private const val InfoIcon = Icons.Info
private const val TipIcon = Icons.Tip
private const val WarnIcon = Icons.Warning
private const val StopIcon = Icons.Trouble

@Composable
private fun AlertTitle(alert: MdAlert) {
    val color = alertColor(alert, Vita.colors)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        val icon = when (alert) {
            MdAlert.Note, MdAlert.Important -> InfoIcon
            MdAlert.Tip -> TipIcon
            MdAlert.Warning -> WarnIcon
            MdAlert.Caution -> StopIcon
        }
        Icon(icon, size = 17.dp * textScale(), color = color)
        Text(alert.title, Vita.type.label.copy(fontWeight = FontWeight(600)), color = color)
    }
}

/** The line that opens a section. Its chevron turns down as the section opens. */
@Composable
private fun FoldHead(block: MdBlock.Fold) {
    val open = MarkdownFolds.isOpen(block.fold)
    val turn by animateFloatAsState(if (open) 1f else 0f, Springs.quick(), label = "fold")
    val mirror = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    Row(
        Modifier.fillMaxWidth().semantics { stateDescription = if (open) say(R.string.core_text_open_state) else say(R.string.core_text_closed_state) }
            .touchRow(label = if (open) say(R.string.core_text_close) else say(R.string.core_text_open), inset = (-8).dp) { MarkdownFolds.toggle(block.fold) }
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Chevron, Modifier.graphicsLayer { rotationZ = -90f * mirror * (1f - turn) }, size = 20.dp, color = Vita.colors.muted)
        Text(block.summary, Vita.type.row, Modifier.weight(1f).padding(vertical = 8.dp))
    }
}

// Copying

/** What a block offers when it is held. It grows out of what has the [origin]. */
internal class HeldMenu(val origin: Origin, val open: () -> Unit)

/** A menu that copies a block as it is or as Markdown. [copy] names the first of the two. */
@Composable
internal fun rememberCopyMenu(title: String, text: () -> String, markdown: () -> String, vararg more: Act, copy: String = say(R.string.core_text_copy)): HeldMenu {
    val menus = LocalMenus.current
    val context = LocalContext.current
    val origin = rememberOrigin(16.dp, 0.dp)
    val now = rememberUpdatedState(Triple(text, markdown, more.toList()))
    return remember(title, copy, menus) {
        HeldMenu(origin) {
            menus.open(
                Menu(
                    MenuHead(title),
                    groups = listOf(
                        listOf(
                            Act(copy, icon = Icons.Copy) { copyText(context, now.value.first()) },
                            Act(say(R.string.core_text_copy_as_markdown), icon = Icons.Contents) { copyText(context, now.value.second()) },
                        ) + now.value.third,
                    ),
                ),
                origin,
            )
        }
    }
}

/**
 * Opens [text] on a sheet of its own, where a finger that rests on a word selects it. In the block itself that opens its menu.
 */
@Composable
internal fun selectAct(title: String, text: () -> String): Act {
    val navigator = LocalNavigator.current
    return Act(say(R.string.core_menu_select_text), icon = Icons.SelectText) {
        navigator.sheet {
            val parts = remember { text().lines().chunked(60).map { it.joinToString("\n") } }
            SheetBody(title) {
                SelectionContainer(Modifier.weight(1f, fill = false)) {
                    LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) { items(parts) { Text(it, Vita.type.code.copy(textDirection = TextDirection.Ltr)) } }
                }
            }
        }
    }
}

/** A long press anywhere on it opens [menu] out of it. */
internal fun Modifier.holdFor(menu: HeldMenu): Modifier = menuOrigin(menu.origin).holdFor(null, menu.open)

/** Whether the finger that is down belongs to something with a menu of its own, inside of what has one too. */
internal class Claim { var taken = false }

/** A long press anywhere on it opens [menu]. It takes the finger from what is inside, but not from scrolling. */
internal fun Modifier.holdFor(menu: () -> Unit): Modifier = holdFor(null, menu)

internal fun Modifier.holdFor(/** What something inside takes the finger with that has a menu of its own. */ claim: Claim?, menu: () -> Unit): Modifier = composed {
    val view = LocalView.current
    val open = rememberUpdatedState(menu)
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            down.consume()
            claim?.taken = false
            if (lifted(down.id, down.position, consume = false) == null && claim?.taken != true) {
                Haptics.lift(view)
                open.value()
                swallow()
            }
        }
    }.semantics { customLongPress(menu) }
}

private fun androidx.compose.ui.semantics.SemanticsPropertyReceiver.customLongPress(menu: () -> Unit) {
    customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction(say(R.string.core_text_copy_options)) { menu(); true })
}
