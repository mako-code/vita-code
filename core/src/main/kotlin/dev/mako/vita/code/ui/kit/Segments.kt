package dev.mako.vita.code.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.keyRing
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.rowText
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.theme.Vita

/**
 * A choice of two to four, always in sight. The bar glides to the chosen one and can be slid there. More than
 * four stand in lines of three, and with words too long for that one stands below the other. [lead] draws a sign
 * before the words. With [scrolls] they stay on one line however many they are, and what does not fit is pulled into sight. Up to [most] share the width where they fit.
 */
@Composable
fun Segments(options: List<String>, selected: Int, modifier: Modifier = Modifier, lead: (@Composable (Int) -> Unit)? = null, scrolls: Boolean = false, most: Int = 4, onSelect: (Int) -> Unit) {
    val glide = rememberGlide()
    val select by rememberUpdatedState(onSelect)
    val choose = remember { { key: Any -> select(key as Int) } }
    val style = Vita.type.label.copy(textAlign = TextAlign.Center)
    val scroll = rememberScrollState()
    // A finger to the side then moves the line, so each of them takes its own touch.
    val long = remember { mutableStateOf(false) }
    val touch: Modifier = if (long.value) Modifier else Modifier.glideTouch(glide, inPage = true, onChoose = choose)
    val ground = Vita.colors.lifted
    val stops = remember { mutableStateOf(emptyList<Int>()) }
    val moves = remember { booleanArrayOf(false) }
    // The chosen one is always in sight.
    if (scrolls) LaunchedEffect(selected, stops.value, scroll.viewportSize) {
        val from = stops.value.getOrNull(selected) ?: return@LaunchedEffect
        val to = stops.value.getOrNull(selected + 1) ?: return@LaunchedEffect
        val aim = ((from + to - scroll.viewportSize) / 2).coerceIn(0, scroll.maxValue)
        if (moves[0]) scroll.animateScrollTo(aim, Springs.spatial()) else scroll.scrollTo(aim)
        moves[0] = scroll.viewportSize > 0
    }
    Layout(
        {
            options.forEachIndexed { index, words ->
                val source = remember { MutableInteractionSource() }
                Box(
                    Modifier.then(if (long.value) Modifier.pointerInput(choose, index) { detectTapGestures(onPress = { if (tryAwaitRelease()) choose(index) }) } else Modifier).semantics(mergeDescendants = true) { role = Role.RadioButton; this.selected = index == selected; onClick { select(index); true } }
                        .onKeyEvent { it.isPress().also { pressed -> if (pressed) select(index) } }.keyRing(source, corner = 14.dp).focusable(interactionSource = source)
                        .glideStop(glide, index, index == selected).heightIn(min = 38.dp).padding(horizontal = 6.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (lead == null) Text(words, style, maxLines = 2) else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        lead(index)
                        if (scrolls) {
                            BasicText(words, Modifier.rowText(), style.copy(color = Vita.colors.ink), maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
                        } else Text(words, style, maxLines = 2)
                    }
                }
            }
        },
        // The touch area is 48 dp high, the ground 46.
        modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 1.dp).background(ground, RoundedCornerShape(18.dp)).selectableGroup()
            .then(if (scrolls) Modifier.clip(RoundedCornerShape(18.dp)).softEnds(ground, scroll, across = true).horizontalScroll(scroll, enabled = long.value) else Modifier)
            .glideOver(glide, 14.dp).then(touch),
    ) { measurables, constraints ->
        if (scrolls && measurables.isNotEmpty()) {
            val edge = 4.dp.roundToPx()
            val room = (constraints.minWidth - edge * 2).coerceAtLeast(0)
            val words = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
            // Prefer a row of complete controls. A sign and the ends of a long name still identify
            // an account. When there isn't room even for that, keep adjacent choices in view as we scroll.
            val compact = if (lead != null && words.size <= most && words.sum() > room) {
                val readable = 36.dp.roundToPx() + 5 * style.fontSize.roundToPx()
                words.map { minOf(it, readable) }
            } else words
            long.value = words.size > most || compact.sum() > room
            val wide = when {
                long.value -> {
                    val limit = if (lead != null && words.size > 1) room - minOf(room / 3, 112.dp.roundToPx()) else Int.MAX_VALUE
                    val padded = words.map { (it + 12.dp.roundToPx()).coerceAtLeast(72.dp.roundToPx()).coerceAtMost(limit) }
                    val extra = (room - padded.sum()).coerceAtLeast(0) / padded.size
                    if (extra == 0) padded else padded.map { it + extra }
                }
                compact.max() <= room / words.size -> List(words.size) { room * (it + 1) / words.size - room * it / words.size }
                else -> compact.map { it + (room - compact.sum()) / words.size }
            }
            val high = maxOf(38.dp.roundToPx(), measurables.maxOf { it.minIntrinsicHeight(Constraints.Infinity) })
            val placed = measurables.mapIndexed { index, one -> one.measure(Constraints.fixed(wide[index], high)) }
            stops.value = placed.runningFold(edge) { x, one -> x + one.width }
            return@Layout layout(maxOf(constraints.minWidth, wide.sum() + edge * 2), high + edge * 2) { placed.forEachIndexed { index, one -> one.placeRelative(stops.value[index], edge) } }
        }
        if (measurables.isEmpty()) return@Layout layout(constraints.maxWidth, 0) { }
        val edge = 4.dp.roundToPx()
        val room = constraints.maxWidth - edge * 2
        val widest = measurables.maxOf { it.maxIntrinsicWidth(Constraints.Infinity) }
        val columns = listOf(if (options.size <= 4) options.size else 3, 2, 1).first { it == 1 || (it <= options.size && widest <= room / it) && (options.size % it == 0 || options.size > 4) }
        val lines = measurables.chunked(columns)
        // As high as asked for when a caller gives more, so the bar fills its ground.
        val high = maxOf(38.dp.roundToPx(), measurables.maxOf { it.minIntrinsicHeight(room / columns) }, if (columns == 1) 44.dp.roundToPx() else 0)
        val placed = lines.map { line -> line.mapIndexed { at, one -> one.measure(Constraints.fixed(room * (at + 1) / columns - room * at / columns, high)) } }
        layout(constraints.maxWidth, (high * lines.size + edge * 2).coerceAtLeast(constraints.minHeight)) {
            placed.forEachIndexed { row, line -> line.forEachIndexed { at, one -> one.placeRelative(edge + room * at / columns, edge + high * row) } }
        }
    }
}

/** A real key that presses what has the focus. */
fun androidx.compose.ui.input.key.KeyEvent.isPress() =
    type == KeyEventType.KeyUp && (key == Key.Enter || key == Key.NumPadEnter || key == Key.DirectionCenter || key == Key.Spacebar)
