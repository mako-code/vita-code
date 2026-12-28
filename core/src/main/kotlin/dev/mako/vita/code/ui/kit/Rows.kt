package dev.mako.vita.code.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.CardRows
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Squircle
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.hair
import dev.mako.vita.code.ui.hyphenated
import dev.mako.vita.code.ui.menu.givesKeys
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchWords
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** How far the words of a row stand from the edge of its card, and how far the bar does. */
internal val RowText = 20.dp
internal val RowBar = 8.dp

/** From this text size on a value stands under its name. */
internal const val LargeText = 1.45f

// Tighter margins for grouped navigation. Rows still grow with text and keep their 48 dp target.
private val LocalCompactRows = staticCompositionLocalOf { false }

/** A card of rows with hairlines, 12 dp from the sides of the page. One bar serves all of them. */
@Composable
fun Rows(modifier: Modifier = Modifier, title: String? = null, compact: Boolean = false, content: @Composable () -> Unit) {
    val glide = rememberGlide()
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        if (title != null) Text(title, Vita.type.label, Modifier.padding(start = 12.dp, end = 12.dp, top = if (compact) 2.dp else 12.dp, bottom = if (compact) 5.dp else 10.dp).semantics { heading() }, color = Vita.colors.muted)
        CompositionLocalProvider(LocalGlide provides glide, LocalCompactRows provides compact) {
            CardRows(Modifier.background(Vita.colors.raised, Squircle(26.dp)).padding(vertical = if (compact) 4.dp else 6.dp).glideOver(glide), RowText, glide, content)
        }
    }
}

/** Rows on a surface that is a card already, such as one over the bar. One bar serves all of them. */
@Composable
fun BarRows(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val glide = rememberGlide()
    CompositionLocalProvider(LocalGlide provides glide) { Box(modifier.glideOver(glide, passes = false)) { content() } }
}

/**
 * A name and its value. The value answers the question before the row is opened. With large text, or when
 * both do not fit beside each other, it stands under the name. With [valueSeen] it always stands there: for a
 * row that opens in its place, and then has the value among its choices. That is read while laying out.
 */
@Composable
fun ValueRow(
    name: String,
    value: String? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
    chosen: Boolean = false,
    note: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    valueSeen: (() -> Float)? = null,
    noteBelow: Boolean = false,
    lead: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) = KitRow(
    name, modifier, enabled, danger, chosen, onClick, lead = lead, trailing = trailing, noteBelow = noteBelow,
    note = if (value != null && valueSeen != null) ({ Text(value, Vita.type.small, Modifier.gives(valueSeen).padding(top = 2.dp).clearAndSetSemantics { }, color = Vita.colors.muted) }) else note?.let { { Note(it) } },
    says = { if (value != null) stateDescription = value },
    value = value?.takeIf { valueSeen == null }?.let { { Text(it, Vita.type.value, Modifier.clearAndSetSemantics { }, color = if (enabled) Vita.colors.muted else Vita.colors.faint, maxLines = 2) } },
)

/** Goes as [seen] goes to 0, and gives its height back with that. */
private fun Modifier.gives(seen: () -> Float): Modifier = layout { measurable, constraints ->
    val whole = measurable.measure(constraints)
    val high = (whole.height * seen().coerceIn(0f, 1f)).roundToInt()
    layout(whole.width, high) { whole.placeWithLayer(0, 0) { alpha = seen().coerceIn(0f, 1f) } }
}

/**
 * One of many things that are known by a picture, a name and a line below it: a project, a computer, a folder. A
 * [path] in that line is cut in its middle. The white bar lies on the chosen one.
 */
@Composable
fun ThingRow(
    name: String, detail: String? = null, modifier: Modifier = Modifier, enabled: Boolean = true, chosen: Boolean = false, path: Boolean = false,
    lead: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit,
) = KitRow(name, modifier, enabled, chosen = chosen, onClick = onClick, note = detail?.let { { Note(it, path) } }, lead = lead, trailing = trailing, says = { }, value = null)

/** One of many things that are known by their name alone. A [word] about it stands quietly right behind it. The white bar lies on the chosen one. */
@Composable
fun NameRow(
    name: String, word: String? = null, note: String? = null, modifier: Modifier = Modifier, enabled: Boolean = true, chosen: Boolean = false,
    trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit,
) = KitRow(name, modifier, enabled, chosen = chosen, onClick = onClick, note = note?.let { { Note(it) } }, trailing = trailing, word = word, says = { }, value = null)

@Composable
private fun Note(words: String, path: Boolean = false) {
    if (path) BasicText(words, Modifier.padding(top = 2.dp), Vita.type.small.copy(color = Vita.colors.muted), maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
    else Text(words, Vita.type.small.hyphenated(), Modifier.padding(top = 2.dp), color = Vita.colors.muted)
}

/** On or off. The whole row toggles, and its value rolls. */
@Composable
fun ToggleRow(name: String, on: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, note: String? = null, onChange: (Boolean) -> Unit) {
    val state = stringResource(if (on) R.string.core_on else R.string.core_off)
    val view = LocalView.current
    KitRow(
        name, modifier, enabled, note = note?.let { { Note(it) } }, onClick = { Haptics.tick(view); onChange(!on) },
        says = { role = Role.Switch; stateDescription = state },
        value = { Figures(state, Vita.type.value, Modifier.clearAndSetSemantics { }, up = on, color = if (!enabled) Vita.colors.faint else if (on) Vita.colors.ink else Vita.colors.muted) },
    )
}

@Composable
private fun KitRow(
    name: String,
    modifier: Modifier,
    enabled: Boolean,
    danger: Boolean = false,
    chosen: Boolean = false,
    onClick: (() -> Unit)? = null,
    note: (@Composable () -> Unit)? = null,
    lead: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    word: String? = null,
    noteBelow: Boolean = false,
    says: androidx.compose.ui.semantics.SemanticsPropertyReceiver.() -> Unit,
    value: (@Composable () -> Unit)?,
) {
    val around = LocalGlide.current
    val glide = around ?: rememberGlide()
    val key = remember { Any() }
    val source = remember { MutableInteractionSource() }
    LaunchedEffect(source, glide) {
        // The bar stays for as long as a real key has the focus here.
        var focused = false
        source.interactions.collectLatest { event ->
            if (event is FocusInteraction) focused = event is FocusInteraction.Focus
            if (event is PressInteraction.Press || focused) {
                glide.touch(key)
            } else if (event is PressInteraction.Release || event is PressInteraction.Cancel || event is FocusInteraction.Unfocus) {
                // Even the quickest tap is answered.
                if (event is PressInteraction.Release) delay(90)
                if (glide.under === key) glide.touch(null)
            }
        }
    }
    Box(
        modifier.cardRow(RowText).fillMaxWidth()
            .then(if (around == null) Modifier.glideOver(glide) else Modifier)
            .semantics(mergeDescendants = true) { if (chosen) selected = true; says() }
            .then(if (onClick != null) Modifier.givesKeys().clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = RowBar).glideStop(glide, key, chosen, enabled && onClick != null).heightIn(min = 48.dp).padding(horizontal = RowText - RowBar, vertical = if (LocalCompactRows.current) 5.dp else 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Column {
            NameAndValue(
                name = {
                    @Composable fun Words() = Column {
                        // A name is never paler than what explains it.
                        val ink = if (!enabled) (if (note == null) Vita.colors.faint else Vita.colors.muted) else if (danger) Vita.colors.rose else Vita.colors.ink
                        if (word == null) Text(name, Vita.type.row.hyphenated(), color = ink) else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(name, Vita.type.row.hyphenated(), Modifier.alignByBaseline(), color = ink)
                            Text(word, Vita.type.small, Modifier.alignByBaseline(), color = Vita.colors.muted)
                        }
                        if (!noteBelow) note?.invoke()
                    }
                    if (lead == null) Words() else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        lead()
                        Words()
                    }
                },
                value = value, trailing = trailing,
            )
            if (noteBelow) note?.invoke()
        }
    }
}

/** Name left, value right. The value goes under the name when the line is too short for both. */
@Composable
fun NameAndValue(name: @Composable () -> Unit, value: (@Composable () -> Unit)?, trailing: (@Composable () -> Unit)? = null, modifier: Modifier = Modifier) {
    val large = LocalDensity.current.fontScale >= LargeText
    Layout({ Box { name() }; Box { value?.invoke() }; Box { trailing?.invoke() } }, modifier.fillMaxWidth()) { (nameOf, valueOf, trailingOf), constraints ->
        val gap = 16.dp.roundToPx()
        val loose = Constraints(maxWidth = constraints.maxWidth)
        val last = trailingOf.measure(loose)
        val room = (constraints.maxWidth - if (last.width > 0) last.width + 12.dp.roundToPx() else 0).coerceAtLeast(0)
        val wants = valueOf.maxIntrinsicWidth(Constraints.Infinity)
        val named = nameOf.maxIntrinsicWidth(Constraints.Infinity)
        val left = room - named - gap
        val beside = wants == 0 || named + gap + wants <= room || (!large && left >= minOf(wants, 88.dp.roundToPx()))
        // A long name beside a short value goes on in a second line, as long as it keeps most of the row.
        val wraps = !beside && !large && wants <= room * 0.34f
        val second = valueOf.measure(Constraints(maxWidth = (if (beside) maxOf(0, if (wants == 0) 0 else room - minOf(named, room) - gap) else room)))
        val first = nameOf.measure(Constraints(maxWidth = if (beside && wants == 0) room else if (beside) minOf(named, room) else if (wraps) room - second.width - gap else room))
        val stacked = !beside && !wraps
        val high = if (stacked) first.height + 2.dp.roundToPx() + second.height else maxOf(first.height, second.height)
        val height = maxOf(high, last.height)
        layout(constraints.maxWidth, height) {
            first.placeRelative(0, if (stacked) (height - high) / 2 else (height - first.height) / 2)
            if (stacked) second.placeRelative(0, (height + high) / 2 - second.height) else second.placeRelative(room - second.width, (height - second.height) / 2)
            last.placeRelative(constraints.maxWidth - last.width, (height - last.height) / 2)
        }
    }
}

/** One thing that is true about what a page shows. Color in [value] only where it has a meaning. */
class Fact(val value: AnnotatedString, val name: String, val onClick: (() -> Unit)? = null) {
    constructor(value: String, name: String, onClick: (() -> Unit)? = null) : this(AnnotatedString(value), name, onClick)

    internal var room: List<String>? = null
        private set

    /** Its figures roll when they change: all of the value, with room for the widest [room], or without any only the number in its words. */
    fun rolls(vararg room: String): Fact = apply { this.room = room.asList() }
}

/** Up to three facts in columns with hairlines. When a value does not fit its column they become lines of name and value. */
@Composable
fun Facts(facts: List<Fact>, modifier: Modifier = Modifier) {
    val line = Vita.colors.line
    val large = LocalDensity.current.fontScale >= LargeText
    val lines = remember { mutableStateOf(emptyList<Int>()) }
    Layout(
        { facts.forEach { FactView(it) } },
        modifier.fillMaxWidth().drawBehind {
            val hair = hair()
            for (at in lines.value) (if (layoutDirection == LayoutDirection.Ltr) at.toFloat() else size.width - at).let { drawLine(line, Offset(it, 2.dp.toPx()), Offset(it, size.height - 2.dp.toPx()), hair) }
        },
    ) { measurables, constraints ->
        if (measurables.isEmpty()) return@Layout layout(constraints.maxWidth, 0) { }
        val gap = 16.dp.roundToPx()
        val wants = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        val equal = (constraints.maxWidth - gap * 2 * (facts.size - 1)) / facts.size
        val spare = constraints.maxWidth - gap * 2 * (facts.size - 1) - wants.sum()
        val columns = !large && spare >= 0
        val widths = if (!columns) List(facts.size) { constraints.maxWidth } else if (wants.all { it <= equal }) List(facts.size) { equal } else wants.map { it + spare / facts.size }
        val placed = measurables.mapIndexed { index, one -> one.measure(Constraints(maxWidth = widths[index])) }
        lines.value = if (columns) (1 until facts.size).map { widths.take(it).sum() + gap * 2 * it - gap } else emptyList()
        val height = if (columns) placed.maxOf { it.height } else placed.sumOf { it.height } + gap * (placed.size - 1)
        layout(constraints.maxWidth, height) {
            var x = 0
            var y = 0
            placed.forEachIndexed { index, one ->
                one.placeRelative(x, y)
                if (columns) x += widths[index] + gap * 2 else y += one.height + gap
            }
        }
    }
}

@Composable
private fun FactView(fact: Fact) = Column(
    Modifier.semantics(mergeDescendants = true) { }.then(fact.onClick?.let { Modifier.touchWords(onClick = it) } ?: Modifier),
) {
    val style = Vita.type.row.copy(fontWeight = FontWeight(600), color = Vita.colors.ink, fontFeatureSettings = "tnum")
    val name = Vita.type.tiny.copy(fontWeight = FontWeight(400))
    val rolls = fact.room
    when {
        rolls == null -> BasicText(fact.value, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
        rolls.isEmpty() -> NumberedText(fact.value.text, style, maxLines = 1)
        else -> Figures(fact.value.text, style, room = rolls, align = Alignment.Start)
    }
    val below = Modifier.padding(top = 2.dp)
    if (rolls == null) Text(fact.name, name, below, color = Vita.colors.muted, maxLines = 1) else NumberedText(fact.name, name, below, color = Vita.colors.muted, maxLines = 1)
}
