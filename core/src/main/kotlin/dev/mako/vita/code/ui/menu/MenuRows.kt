package dev.mako.vita.code.ui.menu

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Squircle
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.hair
import dev.mako.vita.code.ui.hyphenated
import dev.mako.vita.code.ui.icon.MovingIcon
import dev.mako.vita.code.ui.kit.Figures
import dev.mako.vita.code.ui.kit.LargeText
import dev.mako.vita.code.ui.kit.NameAndValue
import dev.mako.vita.code.ui.kit.RowBar
import dev.mako.vita.code.ui.kit.RowText
import dev.mako.vita.code.ui.kit.beneathGlide
import dev.mako.vita.code.ui.kit.glideKeys
import dev.mako.vita.code.ui.kit.glideStop
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita

/** What every choice is for a key, a screen reader and the page it may open. A finger is the group's own. */
@Composable
private fun Modifier.choice(open: OpenMenu, level: Level, entry: Entry): Modifier {
    val picked = open.confirmed === entry
    return semantics(mergeDescendants = true) {
        role = Role.Button
        // In the strip the word itself has changed by then.
        val value = if (picked && entry.icon == null) (entry as? Act)?.done else entry.value?.toString()
        if (value != null) stateDescription = value
        if (picked) liveRegion = LiveRegionMode.Polite
        if ((entry as? Act)?.chosen == true) selected = true
        if (entry.enabled) onClick { open.pick(entry); true } else disabled()
    }.focusRequester(level.place(entry)).glideKeys(level.glide, entry, entry.enabled) { open.pick(entry) }
}

/** The name goes along when its page opens, so its row lets go of it. */
private fun Modifier.nameOf(open: OpenMenu, level: Level, entry: Entry): Modifier = onPlaced { level.names[entry] = it }.drawWithContent {
    val next = open.levels.getOrNull(open.levels.indexOf(level) + 1)
    if (next?.entry !== entry || open.depth.value <= open.levels.indexOf(level)) drawContent()
}

/** The things done most: equal tiles beside each other, or two by two when the words need more room. A word that is only a little too long makes all of them a little smaller. */
@Composable
internal fun Strip(open: OpenMenu, level: Level, entries: List<Entry>) {
    val colors = Vita.colors
    val large = LocalDensity.current.fontScale >= LargeText
    val fit = remember { mutableFloatStateOf(1f) }
    Layout(
        {
            entries.forEach { entry ->
                Box(Modifier.beneathGlide(level.glide) { drawRoundRect(colors.lifted, cornerRadius = CornerRadius(TileCorner.toPx())) }, propagateMinConstraints = true) { Cell(open, level, entry, fit) }
            }
        },
        Modifier.fillMaxWidth().padding(start = StripEdge, end = StripEdge, bottom = StripGap),
    ) { measurables, constraints ->
        val gap = StripGap.roundToPx()
        fun wide(of: Int) = (constraints.maxWidth - gap * (of - 1)) / of
        val share = wide(entries.size) / measurables.maxOf { it.maxIntrinsicWidth(Constraints.Infinity) }.coerceAtLeast(1).toFloat()
        val columns = if (entries.size > 2 && (large || share < Smallest)) 2 else entries.size
        fit.floatValue = if (columns == entries.size && share < 1f) share.coerceAtLeast(Smallest) else 1f
        val lines = measurables.chunked(columns)
        val high = maxOf(68.dp.roundToPx(), measurables.maxOf { it.minIntrinsicHeight(wide(columns)) })
        // The last tile of an odd number has its line for itself.
        val placed = lines.map { line -> line.map { it.measure(Constraints.fixed(wide(line.size), high)) } }
        layout(constraints.maxWidth, high * lines.size + gap * (lines.size - 1)) {
            placed.forEachIndexed { row, line -> line.forEachIndexed { at, one -> one.placeRelative((one.width + gap) * at, (high + gap) * row) } }
        }
    }
}

/** What the tiles do in one sentence, or why one of them can't be chosen now, which there is no room for on it. */
@Composable
internal fun Hint(open: OpenMenu) {
    val words = open.strip.flatten().filter { !it.enabled }.mapNotNull { it.note }.distinct().joinToString("\n").ifEmpty { null } ?: open.menu.hint
    if (words != null) Text(words, Vita.type.small.hyphenated(), Modifier.uncovered(open).padding(start = RowText, end = RowText, top = 4.dp, bottom = 8.dp), color = Vita.colors.muted)
}

private val StripEdge = 12.dp
private val StripGap = 6.dp

/** How small the words on tiles may get before they stand two by two. */
private const val Smallest = 0.85f
private val TileCorner = 16.dp

@Composable
private fun Cell(open: OpenMenu, level: Level, entry: Entry, fit: FloatState) {
    val ink = if (entry.enabled) Vita.colors.ink else Vita.colors.faint
    val done = (entry as? Act)?.done
    val picked = open.confirmed === entry
    Column(
        Modifier.choice(open, level, entry).glideStop(level.glide, entry, enabled = entry.enabled).padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterVertically),
    ) {
        // A pin goes in, and everything else that says it is done becomes a check.
        entry.icon?.let { MovingIcon(if (picked && it != Icons.Pin) Icons.Check else it, level.play(entry), size = 21.dp) { ink } }
        Box(
            Modifier.nameOf(open, level, entry).graphicsLayer { scaleX = fit.floatValue; scaleY = fit.floatValue }.layout { measurable, constraints ->
                // Laid out in its own size, so that asking how wide it wants to be always gets the same answer.
                val word = measurable.measure(if (fit.floatValue < 1f) constraints.copy(maxWidth = Constraints.Infinity) else constraints)
                val wide = minOf(word.width, constraints.maxWidth)
                layout(wide, word.height) { word.place((wide - word.width) / 2, 0) }
            },
        ) {
            if (done != null) Figures(if (picked) done else entry.name, Vita.type.tiny, up = true, color = ink, align = Alignment.CenterHorizontally)
            else Text(entry.name, Vita.type.tiny.copy(textAlign = TextAlign.Center), color = ink, maxLines = 2)
        }
    }
}

/** Rows, with a hairline between groups. [first] says whether something stands above them. */
@Composable
internal fun Groups(open: OpenMenu, level: Level, first: Boolean) {
    val colors = Vita.colors
    val groups = level.groups.filter { it.isNotEmpty() }
    val signed = groups.any { group -> group.any { it.icon != null } }
    groups.forEachIndexed { index, group ->
        val lined = index > 0 || !first
        Column(
            Modifier.fillMaxWidth().beneathGlide(level.glide) { if (lined) drawLine(colors.line, Offset(RowText.toPx(), 0f), Offset(size.width - RowText.toPx(), 0f), hair()) }
                .padding(top = if (lined) 6.dp else 0.dp, bottom = 6.dp),
        ) {
            if (level.entry == null) open.menu.headings[group.first()]?.let { label ->
                Text(androidx.compose.ui.res.stringResource(label), Vita.type.small,
                    Modifier.padding(horizontal = RowText, vertical = 6.dp).semantics { heading() }, color = colors.muted)
            }
            group.forEachIndexed { at, entry ->
                (entry as? Act)?.drawn?.let { DrawnRow(open, level, entry, it, lined = at > 0) }
                    ?: EntryRow(open, level, entry, signed)
            }
        }
    }
}

/** A row that draws itself. With [lined] a hairline stands above it, which stands back where the bar is. */
@Composable
private fun DrawnRow(open: OpenMenu, level: Level, entry: Act, drawn: Drawn, lined: Boolean) {
    val line = Vita.colors.line
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Box(
        Modifier.uncovered(open).choice(open, level, entry).fillMaxWidth().onPlaced { place[0] = it }
            .beneathGlide(level.glide) {
                val seen = 1f - level.glide.nearness(place[0], 0f, 1.dp.toPx())
                val ltr = layoutDirection == LayoutDirection.Ltr
                val from = (RowText + drawn.inset).toPx()
                if (lined && seen > 0f) drawLine(line, Offset(if (ltr) from else RowText.toPx(), 0f), Offset(size.width - if (ltr) RowText.toPx() else from, 0f), hair(), alpha = seen)
            }
            .padding(horizontal = RowBar).glideStop(level.glide, entry, entry.chosen, entry.enabled).heightIn(min = 60.dp).padding(horizontal = RowText - RowBar, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) { drawn.content() }
}

/** With [signed] the names begin where an icon has its place, whether this one has it or not. */
@Composable
private fun EntryRow(open: OpenMenu, level: Level, entry: Entry, signed: Boolean) {
    val colors = Vita.colors
    val asked = open.asking === entry
    val turned by animateFloatAsState(if (asked) 1f else 0f, Springs.settle(), label = "ask")
    val picked = open.confirmed === entry
    val danger = (entry as? Ask)?.danger == true || (entry as? Act)?.danger == true
    val ink = if (!entry.enabled) colors.faint else if (danger) colors.rose else colors.ink
    Box(Modifier.uncovered(open).fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        if (!asked || turned < 0.5f) Row(
            Modifier.then(if (asked) Modifier.clearAndSetSemantics { } else Modifier.choice(open, level, entry)).fillMaxWidth().padding(horizontal = RowBar)
                .glideStop(level.glide, entry, (entry as? Act)?.chosen == true, entry.enabled && !asked)
                .heightIn(min = 48.dp).padding(horizontal = RowText - RowBar, vertical = 10.dp).graphicsLayer { alpha = (1f - turned * 2f).coerceIn(0f, 1f) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (signed) RowSign(entry, level, picked, if (!entry.enabled) colors.faint else if (danger) colors.rose else colors.muted, if (danger) colors.rose else colors.ink)
            Column(Modifier.weight(1f)) {
                val value = if (picked) (entry as Act).done else entry.value
                NameAndValue(
                    name = { Text(entry.name, Vita.type.row, Modifier.nameOf(open, level, entry), color = ink) },
                    value = if (value == null && (entry as? Act)?.done == null) null else ({ EntryValue(entry, value, picked) }),
                )
                entry.note?.let { Text(it, Vita.type.small.hyphenated(), Modifier.padding(top = 1.dp), color = colors.muted) }
            }
            if (entry is Page || entry is Panel) Onward(if (entry.enabled) colors.muted else colors.faint)
        }
        if (asked || turned > 0.5f) AskRow(entry as Ask, open, { turned })
    }
}

/** The picture before a name. Quieter than that, and as dark as that under the white bar. */
@Composable
private fun RowSign(entry: Entry, level: Level, picked: Boolean, color: Color, under: Color) {
    val size = 20.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.4f)
    Box(Modifier.padding(end = 14.dp).size(size)) {
        entry.icon?.let { MovingIcon(if (picked && it != Icons.Pin) Icons.Check else it, level.play(entry), size = size) { if (level.glide.inking) under else color } }
    }
}

/** The arrow of a row that opens a page. */
@Composable
private fun Onward(color: Color) = Icon(Icons.Next, Modifier.padding(start = 8.dp).offset(x = 4.dp), size = 18.dp, color = color)

@Composable
private fun EntryValue(entry: Entry, value: CharSequence?, picked: Boolean) {
    val color = if (entry.enabled) Vita.colors.muted else Vita.colors.faint
    if ((entry as? Act)?.done != null) Figures(value?.toString().orEmpty(), Vita.type.value, Modifier.clearAndSetSemantics { }, up = true, color = if (picked) Vita.colors.ink else color)
    else BasicText(if (value is AnnotatedString) value else AnnotatedString(value.toString()), Modifier.clearAndSetSemantics { }, Vita.type.value.copy(color = color), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The question in the place of what was chosen, with both answers beside it, or below it when they need the room. */
@Composable
private fun AskRow(ask: Ask, open: OpenMenu, seen: () -> Float) = Layout(
    {
        Text(ask.question, Vita.type.row, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Answer(stringResource(R.string.core_cancel), Vita.colors.lifted, Vita.colors.ink) { open.ask(null) }
        Answer(ask.yes, if (ask.danger) Vita.colors.rose else Vita.colors.accent, Vita.colors.onAccent) { open.agree() }
    },
    Modifier.focusRequester(open.answers).focusGroup().fillMaxWidth().padding(start = RowText, end = 12.dp).heightIn(min = 48.dp).graphicsLayer { alpha = (seen() * 2f - 1f).coerceIn(0f, 1f); translationY = (1f - seen()) * 8.dp.toPx() },
) { (question, no, yes), constraints ->
    val gap = 8.dp.roundToPx()
    val room = constraints.maxWidth
    val loose = Constraints(maxWidth = room)
    val answers = no.maxIntrinsicWidth(Constraints.Infinity) + gap + yes.maxIntrinsicWidth(Constraints.Infinity)
    if (question.maxIntrinsicWidth(Constraints.Infinity) + 12.dp.roundToPx() + answers <= room) {
        val placed = listOf(question, no, yes).map { it.measure(loose) }
        val high = maxOf(constraints.minHeight, placed.maxOf { it.height })
        layout(room, high) {
            placed[0].placeRelative(0, (high - placed[0].height) / 2)
            // In the order they are read, which is the way a Tab goes.
            placed[1].placeRelative(room - placed[2].width - gap - placed[1].width, (high - placed[1].height) / 2)
            placed[2].placeRelative(room - placed[2].width, (high - placed[2].height) / 2)
        }
    } else {
        val words = question.measure(loose)
        val half = Constraints.fixedWidth((room - gap) / 2)
        val pair = listOf(no, yes).map { it.measure(half) }
        val top = 12.dp.roundToPx()
        layout(room, top + words.height + 4.dp.roundToPx() + pair.maxOf { it.height } + 4.dp.roundToPx()) {
            words.placeRelative(0, top)
            pair[0].placeRelative(0, top + words.height + 4.dp.roundToPx())
            pair[1].placeRelative(room - pair[1].width, top + words.height + 4.dp.roundToPx())
        }
    }
}

/** 36 dp high to see and 48 dp to touch. */
@Composable
private fun Answer(words: String, fill: Color, ink: Color, onClick: () -> Unit) = Box(Modifier.press(onClick = onClick).heightIn(min = 48.dp).padding(vertical = 6.dp), contentAlignment = Alignment.Center, propagateMinConstraints = true) {
    Box(Modifier.background(fill, Squircle(13.dp)).padding(horizontal = 14.dp, vertical = 8.dp), contentAlignment = Alignment.Center) { Text(words, Vita.type.label, color = ink, maxLines = 1) }
}
