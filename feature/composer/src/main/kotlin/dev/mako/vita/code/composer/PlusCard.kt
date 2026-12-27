package dev.mako.vita.code.composer

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.OverCard
import dev.mako.vita.code.ui.dock.OverCardHost
import dev.mako.vita.code.ui.kit.Glide
import dev.mako.vita.code.ui.kit.beneathGlide
import dev.mako.vita.code.ui.kit.cardGround
import dev.mako.vita.code.ui.kit.glideKeys
import dev.mako.vita.code.ui.kit.glideOver
import dev.mako.vita.code.ui.kit.glideStop
import dev.mako.vita.code.ui.kit.glideTouch
import dev.mako.vita.code.ui.kit.rememberGlide
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.theme.Vita

/** Something the plus offers. [sign] draws it where a plain icon says too little. */
internal class PlusItem(val name: String, val icon: String, val value: String? = null, val sign: (@Composable () -> Unit)? = null, /** What it does, where the card has room to say so. */ val detail: String? = null, /** Why it can't be had now. It keeps its place and says so. */ val blocked: String? = null, val run: () -> Unit)

/** The card behind the plus. A finger that came down on the plus may slide on into it. */
@Stable
internal class PlusCard {
    val card = OverCard()
    val shown: Boolean get() = card.shown
    var plus = Rect.Zero
    /** The bars of its parts. One of them lies under the finger. */
    internal var glides: List<Glide> = emptyList()
    internal var choose: (Any) -> Unit = {}

    fun toggle() = if (shown) close() else open()
    fun open() = card.open { plus }
    fun close() = card.close()

    fun slide(place: Offset) { glides.forEach { it.overFrom(place) } }
    fun letGo(take: Boolean) { glides.mapNotNull { it.letGo(take) }.firstOrNull()?.let(choose) }
}

/** On the plus: a finger that slides on from it opens the card and takes the choice where it lets go. */
internal fun Modifier.slidesInto(plus: PlusCard, enabled: Boolean): Modifier = if (!enabled) this else composed {
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    onPlaced { place[0] = it }.pointerInput(plus) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (plus.shown) return@awaitEachGesture
            var slides = false
            var taken = false
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    // Android took the finger for a gesture of its own. Nothing is chosen.
                    if (change.isConsumed) break
                    // A hand that only rests shakes a little.
                    if (!slides && change.pressed && (change.position - down.position).getDistance() > viewConfiguration.touchSlop * 1.5f) {
                        slides = true
                        plus.open()
                    }
                    if (!slides) if (change.pressed) continue else break
                    change.consume()
                    val here = place[0]?.takeIf { it.isAttached } ?: break
                    if (change.pressed) plus.slide(here.positionInRoot() + change.position) else { taken = true; break }
                }
            } finally {
                if (slides) plus.letGo(taken)
            }
        }
    }
}

/** What belongs together behind the plus: [tiles] beside each other, and [rows] below them. */
internal class PlusGroup(val name: String, val tiles: List<PlusItem> = emptyList(), val rows: List<PlusItem> = emptyList()) {
    val empty: Boolean get() = tiles.isEmpty() && rows.isEmpty()
}

/**
 * Everything the plus offers, at once. What brings something in stands [first], in its place however much there is below
 * it. Under it come the [groups], each with its name where there is more than one.
 */
@Composable
internal fun PlusCardHost(plus: PlusCard, first: List<PlusItem>, groups: List<PlusGroup>) {
    val large = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val shown = groups.filterNot { it.empty }
    val high = (shown.sumOf { it.rows.size } * 48 + (shown.count { it.tiles.isNotEmpty() } + 1) * 84 + if (shown.size > 1) shown.size * 38 else 0) * large
    OverCardHost(plus.card, stringResource(R.string.composer_add), high.dp + 20.dp) { Offers(plus, first, shown) }
}

@Composable
private fun Offers(plus: PlusCard, first: List<PlusItem>, groups: List<PlusGroup>) {
    val colors = Vita.colors
    val top = rememberGlide()
    val rest = rememberGlide()
    val all by rememberUpdatedState(first + groups.flatMap { it.tiles + it.rows })
    val choose = remember(plus) {
        { key: Any ->
            all.find { it.name == key }?.let {
                plus.close()
                it.run()
            }
            Unit
        }
    }
    SideEffect {
        plus.glides = listOf(top, rest)
        plus.choose = choose
    }
    val scroll = rememberScrollState()
    val scrolls = scroll.maxValue in 1 until Int.MAX_VALUE
    @Composable fun Modifier.offers(item: PlusItem, glide: Glide): Modifier = glideKeys(glide, item.name) { choose(item.name) }.clearAndSetSemantics {
        contentDescription = listOfNotNull(item.name, item.value).joinToString(", ")
        role = Role.Button
        onClick { choose(item.name); true }
    }.glideStop(glide, item.name)
    Column(Modifier.fillMaxWidth()) {
        if (first.isNotEmpty()) Box(Modifier.fillMaxWidth().glideOver(top, 20.dp).glideTouch(top, onChoose = choose).padding(start = 8.dp, end = 8.dp, top = 8.dp)) { OfferTiles(first, top) { offers(it, top) } }
        Column(Modifier.weight(1f, fill = false).fillMaxWidth().softEnds(colors.sheet, scroll).verticalScroll(scroll).glideOver(rest, 20.dp).glideTouch(rest, inPage = scrolls, onChoose = choose).padding(8.dp)) {
            groups.forEach { group ->
                if (groups.size > 1) Text(group.name, Vita.type.label, Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 8.dp).semantics { heading() }, color = colors.muted)
                if (group.tiles.isNotEmpty()) OfferTiles(group.tiles, rest) { offers(it, rest) }
                group.rows.forEachIndexed { index, item -> OfferRow(item, rest, if (index < group.rows.lastIndex) Modifier.hairBelow(rest) else Modifier, Modifier.offers(item, rest)) }
            }
        }
    }
}

@Composable
private fun OfferRow(item: PlusItem, glide: Glide, line: Modifier, touch: Modifier) = Row(
    line.fillMaxWidth().then(touch).padding(horizontal = 14.dp, vertical = 13.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
) {
    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { item.sign?.invoke() ?: Icon(item.icon, size = 21.dp, color = Vita.colors.muted) }
    Text(item.name, Vita.type.row, Modifier.weight(1f))
    item.value?.let { Text(it, Vita.type.value, color = Vita.colors.muted, maxLines = 1) }
}

/** A hairline to the next row, which gives way to the bar. */
@Composable
private fun Modifier.hairBelow(glide: Glide): Modifier = Vita.colors.line.let { line ->
    beneathGlide(glide) { if (glide.under == null) drawLine(line, Offset(14.dp.toPx(), size.height), Offset(size.width - 14.dp.toPx(), size.height), 0.75.dp.toPx().coerceAtLeast(1f)) }
}

/**
 * Tiles that fill their lines evenly. None is ever alone on its line beside others. Where the words are too long for that
 * they stand two by two, and where even that is too narrow, or there is only one, each has a row of its own.
 */
@Composable
private fun OfferTiles(items: List<PlusItem>, glide: Glide, touch: @Composable Modifier.(PlusItem) -> Modifier) {
    if (items.isEmpty()) return
    Layout({
        items.forEach { item ->
            Layout(
                {
                    item.sign?.invoke() ?: Icon(item.icon, size = 22.dp)
                    Text(item.name, Vita.type.label.copy(textAlign = TextAlign.Center), maxLines = 1)
                },
                Modifier.cardGround(Vita.colors.lifted, 20.dp, glide).touch(item),
            ) { (icon, name), constraints ->
                val sign = icon.measure(Constraints())
                if (!constraints.hasBoundedWidth) return@Layout name.measure(Constraints()).let { layout(maxOf(sign.width, it.width), sign.height + it.height) { } }
                val high = constraints.minHeight
                val wide = constraints.maxWidth
                // As wide as the card it is a row, with its sign before the name.
                if (constraints.minHeight < RowLow.roundToPx()) {
                    val words = name.measure(Constraints(maxWidth = (wide - 50.dp.roundToPx()).coerceAtLeast(0)))
                    val tall = maxOf(high, words.height + 24.dp.roundToPx())
                    layout(wide, tall) {
                        sign.placeRelative(14.dp.roundToPx(), (tall - sign.height) / 2)
                        words.placeRelative(50.dp.roundToPx(), (tall - words.height) / 2)
                    }
                } else {
                    val words = name.measure(Constraints(maxWidth = wide))
                    val gap = 7.dp.roundToPx()
                    val tall = maxOf(high, sign.height + gap + words.height + 26.dp.roundToPx())
                    layout(wide, tall) {
                        val top = (tall - sign.height - gap - words.height) / 2
                        sign.place((wide - sign.width) / 2, top)
                        words.place((wide - words.width) / 2, top + sign.height + gap)
                    }
                }
            }
        }
    }) { parts, constraints ->
        val gap = 8.dp.roundToPx()
        val width = constraints.maxWidth
        val needs = parts.maxOf { it.maxIntrinsicWidth(Constraints.Infinity) } + 12.dp.roundToPx()
        fun fits(line: List<*>) = (width - gap * (line.size - 1)) / line.size >= needs
        val even = spread(items)
        val shown = even.takeIf { it.all(::fits) } ?: items.chunked(2).takeIf { items.size % 2 == 0 && it.all(::fits) } ?: items.map { listOf(it) }
        val alone = shown.all { it.size == 1 }
        val high = if (alone) 48.dp.roundToPx() else 76.dp.roundToPx()
        var at = 0
        val placed = shown.map { line ->
            line.mapIndexed { index, _ ->
                val from = (width + gap) * index / line.size
                from to parts[at++].measure(Constraints(minWidth = (width + gap) * (index + 1) / line.size - gap - from, maxWidth = (width + gap) * (index + 1) / line.size - gap - from, minHeight = high))
            }
        }
        val talls = placed.map { line -> line.maxOf { it.second.height } }
        layout(width, talls.sum() + gap * (talls.size - 1)) {
            var y = 0
            placed.forEachIndexed { index, line ->
                line.forEach { (x, tile) -> tile.placeRelative(x, y) }
                y += talls[index] + gap
            }
        }
    }
}

private val RowLow = 60.dp

/** [items] in lines of three, and of two where one would be left over. */
internal fun <T> spread(items: List<T>): List<List<T>> {
    val twos = when (items.size % 3) { 0 -> 0; 1 -> 2; else -> 1 }
    val first = (twos * 2).coerceAtMost(items.size)
    return items.take(first).chunked(2) + items.drop(first).chunked(3)
}

/** How full the agent's memory is, as a small ring. */
@Composable
internal fun MemoryRing(share: Float) {
    val colors = Vita.colors
    Spacer(Modifier.size(18.dp).drawBehind {
        val line = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
        val at = Offset(line.width / 2, line.width / 2)
        val round = Size(size.width - line.width, size.height - line.width)
        drawArc(colors.ink, 0f, 360f, false, at, round, alpha = 0.14f, style = line)
        if (share > 0f) drawArc(colors.muted, -90f, 360f * share, false, at, round, style = line)
    })
}
