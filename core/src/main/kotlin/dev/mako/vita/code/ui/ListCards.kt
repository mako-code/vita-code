package dev.mako.vita.code.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.mirrorsWave
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The cards of a list whose rows move, each of them one surface. A card ends where its last row does. When another
 * row becomes the last one, or it changes its height, the edge goes there on the spring the rows move on, from where
 * it is and with the speed it has. Its corners go with it, and nothing on the card is seen beyond them. The same goes
 * for the upper edge.
 *
 * The rows draw the card between them. Only while they are apart, or an edge is on its way, the list draws it below
 * them, so scrolling draws nothing anew.
 */
@Stable
class ListCards internal constructor(private val scope: CoroutineScope, internal val corner: Dp) {
    /** One end of a card: how far it is from the row it belongs to, and how fast it goes there. */
    internal class Edge(var away: Float = 0f, var speed: Float = 0f) {
        var job: Job? = null

        fun rest() {
            job?.cancel()
            away = 0f
            speed = 0f
        }
    }

    internal class Card(val first: Any, val last: Any) {
        val upper = Edge()
        val lower = Edge()

        /** Where it is, from the upper edge of the list. */
        var from = 0f
        var to = 0f

        /** Its first and its last row, while they are in sight. */
        var head: CardRowNode? = null
        var foot: CardRowNode? = null
        var headHeight = -1f
        var footHeight = -1f

        /** All of its rows are new and fade in, each with its part of the card. */
        var comes = false
        var moves = false
        var rowsFrom = 0f
        var rowsTo = 0f
        var rowsHeight = 0f
        var counted = 0
    }

    /** Where everything was before the rows changed. */
    private class Before(val cards: Map<Any, Card>, val rows: Map<Any, Pair<Float, Card>>)

    private var keys: List<Any> = emptyList()
    private var places: List<CardPlace?> = emptyList()
    private var cards: Map<Any, Card> = emptyMap()
    private var animates = true
    private var before: Before? = null
    private var starts = false
    private var pass = 0

    internal var ground: CardGroundNode? = null
    internal var surface: Surface? = null
    internal val rows = ArrayList<CardRowNode>()
    internal val shown = ArrayList<Card>()

    /** Tells which rows there are and where each stands in its card. Without [animated] rows jump to their places, and so do the edges. */
    fun follow(keys: List<Any>, places: List<CardPlace?>, animated: Boolean = true) {
        animates = animated
        if (keys == this.keys && places == this.places) return
        this.keys = keys
        this.places = places
        val was = cards
        shown.forEach { it.upper.job?.cancel(); it.lower.job?.cancel() }
        val known = HashMap<Any, Pair<Float, Card>>()
        rows.forEach { row -> was[row.key]?.takeIf { row.known }?.let { known[row.key] = row.y to it } }
        // Twice before the list was laid out: what it looked like is still what it looked like then.
        if (before == null) before = Before(was, known)
        cards = cardsOf(keys, places)
        rows.forEach { it.card = cards[it.key] }
        val now = before
        scope.launch {
            // Nothing of it is in sight, or the list would have been arranged by now.
            repeat(2) { withFrameNanos { } }
            if (before === now) before = null
        }
    }

    /** Lets the edges go, once the list is laid out and all of them know how far they have to. */
    private fun begin() {
        if (starts) return
        starts = true
        scope.launch {
            starts = false
            before = null
            shown.forEach { card ->
                go(card.upper)
                go(card.lower)
                if (card.comes) scope.launch {
                    delay(ComesMs)
                    card.comes = false
                    ground?.invalidateDraw()
                }
            }
        }
    }

    /** A row that stands alone is a card of its own, wherever it is on the way between the others. */
    private fun cardsOf(keys: List<Any>, places: List<CardPlace?>): Map<Any, Card> {
        val made = HashMap<Any, Card>()
        val open = ArrayList<Any>()
        fun close() {
            if (open.isEmpty()) return
            val card = Card(open.first(), open.last())
            open.forEach { made[it] = card }
            open.clear()
        }
        keys.forEachIndexed { index, key ->
            val place = places[index]
            when {
                place == null -> close()
                place.first && place.last -> made[key] = Card(key, key)
                else -> {
                    if (place.first) close()
                    open += key
                    if (place.last) close()
                }
            }
        }
        close()
        return made
    }

    internal fun add(row: CardRowNode) {
        row.card = cards[row.key]
        rows += row
    }

    internal fun remove(row: CardRowNode) {
        rows -= row
        arrange()
    }

    /** One of the rows has a place. The first one that hears of new places looks after all of them. */
    internal fun placed(row: CardRowNode) {
        val list = ground?.at ?: return
        if (row.known && !row.look(list)) return
        rows.forEach { it.look(list) }
        row.known = true
        row.look(list)
        arrange()
    }

    private fun arrange() {
        val list = ground ?: return
        pass++
        shown.clear()
        for (index in rows.indices) {
            val row = rows[index]
            val card = row.card ?: continue
            if (!row.known) continue
            if (card.counted != pass) {
                card.counted = pass
                shown += card
                card.head = null
                card.foot = null
                card.rowsFrom = row.y
                card.rowsTo = row.y + row.height
                card.rowsHeight = 0f
            }
            if (row.key == card.first) card.head = row
            if (row.key == card.last) card.foot = row
            card.rowsFrom = minOf(card.rowsFrom, row.y)
            card.rowsTo = maxOf(card.rowsTo, row.y + row.height)
            card.rowsHeight += row.height
        }
        val round = list.round
        // An end that is out of sight is a little beyond the list.
        val above = -2 * round
        val below = list.height + 2 * round
        var draws = false
        for (index in shown.indices) {
            val card = shown[index]
            val upper = card.upper
            val lower = card.lower
            // A fold can start with several zero-height rows that have no coordinates yet.
            // Anchor to the revealed rows in that case, not the edge of the screen.
            val top = card.head?.y ?: if (!animates && card.rowsFrom > 0f) card.rowsFrom else above
            val bottom = card.foot?.let { it.y + it.height }
                ?: if (!animates && card.rowsTo < list.height) card.rowsTo else below
            val was = before
            if (was != null) take(card, was, top, bottom) else {
                follow(upper, card.from, card.head, card.headHeight, top, lower = false)
                follow(lower, card.to, card.foot, card.footHeight, bottom, lower = true)
            }
            card.headHeight = card.head?.height ?: -1f
            card.footHeight = card.foot?.height ?: -1f
            card.from = top + upper.away
            card.to = maxOf(card.from, bottom + lower.away)
            val moved = card.moves
            card.moves = upper.away != 0f || lower.away != 0f || abs(card.rowsTo - card.rowsFrom - card.rowsHeight) > 0.5f
            draws = draws || card.moves || moved
        }
        if (before != null) begin()
        if (draws) list.invalidateDraw()
        surface?.lie(above, below)
        for (index in rows.indices) rows[index].let { if (it.known) it.within(round) }
    }

    /** A row that is still the last one but has another height, or that has only now come into sight. */
    private fun follow(edge: Edge, at: Float, row: CardRowNode?, height: Float, to: Float, lower: Boolean) {
        if ((row == null) != (height < 0f)) return edge.rest()
        if (!lower || row == null || row.height == height || !animates) return
        edge.away = at - row.was + row.y - to
        go(edge)
    }

    /** Gives a card the edges of the one it was before, where they are now. */
    private fun take(card: Card, was: Before, top: Float, bottom: Float) {
        val upper = card.upper
        val lower = card.lower
        upper.rest()
        lower.rest()
        var old: Card? = null
        var most = 0
        for (index in rows.indices) {
            val one = rows[index].takeIf { it.known && it.card === card }?.let { was.rows[it.key] }?.second ?: continue
            val same = rows.count { it.known && it.card === card && was.rows[it.key]?.second === one }
            if (same > most) { most = same; old = one }
        }
        card.comes = old == null && was.cards.isNotEmpty() && animates
        for (index in rows.indices) rows[index].let { row ->
            // It comes from another card, and is not to be seen only once the edge has reached it.
            if (row.known && row.card === card) row.guest = animates && old != null && was.rows[row.key]?.second.let { it != null && it !== old }
        }
        if (old == null || !animates) return
        var highest: CardRowNode? = null
        var lowest: CardRowNode? = null
        for (index in rows.indices) {
            val row = rows[index]
            if (!row.known || row.card !== card || was.rows[row.key]?.second !== old) continue
            if (highest == null || row.y < highest.y) highest = row
            if (lowest == null || row.y > lowest.y) lowest = row
        }
        /** The edge moves with the row it was at, if that is here, else with the one next to it. */
        fun start(edge: Edge, from: Edge, at: Float, end: Any, next: CardRowNode?, to: Float) {
            val there = cards[end]
            if (there != null && there !== card) return
            // That row can have been out of sight, and nobody knows where it was.
            val row = rows.find { it.known && it.key == end && it.card === card && it.key in was.rows } ?: next ?: return
            val away = at + row.y - was.rows.getValue(row.key).first - to
            if (abs(away) < 0.5f) return
            edge.away = away
            edge.speed = from.speed
        }
        start(upper, old.upper, old.from, old.first, highest, top)
        start(lower, old.lower, old.to, old.last, lowest, bottom)
    }

    private fun go(edge: Edge) {
        edge.job?.cancel()
        if (edge.away == 0f) return
        edge.job = scope.launch {
            animate(edge.away, 0f, edge.speed, Springs.spatial()) { away, speed ->
                edge.away = away
                edge.speed = speed
                arrange()
            }
            edge.away = 0f
            edge.speed = 0f
            arrange()
        }
    }

    /**
     * Where the card of one row is, for a [CardSurface]. While the [list] is scrolled it goes with a row of the card, in
     * the same frame. Keep the two rounded ends just outside the viewport when they scroll out of sight.
     */
    internal inner class Surface(private val list: LazyListState) {
        /** A row, and how far above it the card begins. */
        private inner class Anchor(val key: Any, val away: Float) {
            fun top(): Float? = place(key)?.let { it + away }
            fun same(other: Anchor?) = other != null && other.key == key && abs(other.away - away) < 0.5f
        }

        private var row: Any? = null

        /** The highest and the lowest row in sight. One of them is still there when the other has left. */
        private var high by mutableStateOf<Anchor?>(null)
        private var low by mutableStateOf<Anchor?>(null)
        var height by mutableFloatStateOf(0f)
            private set
        private var last = 0f

        /** What the wave leaves on it, for a menu that grows out of one of its rows. */
        var look: GraphicsLayer? = null

        /** How far above a row that is at [y] it begins. */
        fun above(y: Float): Float = last - y

        private fun place(key: Any): Float? = list.layoutInfo.let { info -> info.visibleItemsInfo.find { it.key == key }?.let { (it.offset - info.viewportStartOffset).toFloat() } }

        /** Its upper end now, from the upper edge of the list. */
        fun top(): Float {
            (high?.top() ?: low?.top())?.let { last = it }
            return last
        }

        /** Lies below the row with this [key] and all of its card, or closes once there is none. */
        suspend fun follow(key: Any?) {
            row = key
            if (key != null) {
                // The rows are laid out by then, also when none of them has moved.
                withFrameNanos { }
                arrange()
                return
            }
            top()
            high = null
            low = null
            animate(height, 0f, 0f, Springs.spatial()) { value, _ -> height = value.coerceAtLeast(0f) }
        }

        /** The [card] lies on this, and needs nothing else between its rows. */
        fun under(card: Card): Boolean = row?.let(cards::get) === card

        fun lie(above: Float, below: Float) {
            val card = row?.let(cards::get) ?: return
            if (card.counted != pass) {
                high = null
                low = null
                height = 0f
                return
            }
            // Bound the layer to the viewport plus a corner margin. Keeping a scrolled-off end
            // anchored to a row would grow the layer with the distance travelled in a long card.
            val from = card.from.coerceIn(above, below)
            val to = card.to.coerceIn(above, below)
            last = from
            height = to - from
            if (from == above) {
                // In the middle of a long card this is fixed. No per-frame anchors are needed.
                high = null
                low = null
                return
            }
            var first: CardRowNode? = null
            var end: CardRowNode? = null
            for (index in rows.indices) {
                val one = rows[index].takeIf { it.known && it.card === card } ?: continue
                if (first == null || one.y < first.y) first = one
                if (end == null || one.y > end.y) end = one
            }
            fun anchor(one: CardRowNode?): Anchor? = one?.let { place(it.key) }?.let { Anchor(one.key, from - it) }
            anchor(first)?.let { if (!it.same(high)) high = it }
            anchor(end)?.let { if (!it.same(low)) low = it }
        }
    }

    private companion object {
        /** A new row is fully there after this, whatever it waited for. */
        const val ComesMs = 700L
    }
}

/** The cards of one list. Give them to its rows with [part], and to the list itself with [cardGround]. */
@Composable
fun rememberListCards(keys: List<Any>, places: List<CardPlace?>, corner: Dp = 22.dp, animated: Boolean = true): ListCards {
    val scope = rememberCoroutineScope()
    val cards = remember(corner) { ListCards(scope, corner) }
    SideEffect { cards.follow(keys, places, animated) }
    return cards
}

/** On the list, around all of its rows. */
@Composable
fun Modifier.cardGround(cards: ListCards): Modifier = graphicsLayer { }.then(CardGroundElement(cards, Vita.colors.raised))

/**
 * One row of one of the [cards], with the thin line to the next one, which starts at [textStart] and ends [end] from the
 * edge of the page. A row that is [free] is on a way of its own, and draws what it lies on itself. One that is [clear]
 * lies on a [CardSurface].
 */
@Composable
fun Modifier.cardPart(cards: ListCards, key: Any, textStart: Dp = 24.dp, end: Dp = 24.dp, free: Boolean = false, clear: Boolean = false): Modifier =
    then(CardRowElement(cards, key, textStart, end, Vita.colors.raised, Vita.colors.line, free, clear))

/**
 * The one card of a list that reflects the wave: the ground of all rows that are [cardPart]s of the card with the row
 * [key] and clear. It stands beside the [list], below it, and has the height the card has. Without a row it closes. While
 * it does not [shine] it is a card like all others.
 */
@Composable
fun CardSurface(cards: ListCards, list: LazyListState, key: Any?, shine: Boolean) {
    val surface = remember(cards, list) { cards.Surface(list).also { cards.surface = it } }
    LaunchedEffect(surface, key) { surface.follow(key) }
    val light = animateFloatAsState(if (shine) 1f else 0f, Springs.settle(), label = "light")
    val shines by remember { derivedStateOf { light.value > 0f } }
    val cardShape = remember(cards.corner) { RoundedCornerShape(cards.corner) }
    Box(
        Modifier.zIndex(-1f).layout { measurable, constraints ->
            val side = CardSide.roundToPx()
            val card = measurable.measure(Constraints.fixed((constraints.maxWidth - 2 * side).coerceAtLeast(0), surface.height.roundToInt()))
            layout(constraints.maxWidth, 0) { card.place(side, surface.top().roundToInt()) }
        }.background(Vita.colors.raised, cardShape),
    ) {
        if (!shines) return@Box
        val look = rememberGraphicsLayer()
        DisposableEffect(surface, look) { surface.look = look; onDispose { surface.look = null } }
        // A short card can end inside the reflection. Keep the light inside both bottom corners.
        Box(
            Modifier.fillMaxSize()
                .drawWithContent { look.record { this@drawWithContent.drawContent() }; drawLayer(look) }
                .graphicsLayer {
                    alpha = light.value
                    clip = true
                    shape = cardShape
                }
                .mirrorsWave(cardShape) { light.value == 1f },
        )
    }
}

private data class CardGroundElement(val cards: ListCards, val color: Color) : ModifierNodeElement<CardGroundNode>() {
    override fun create() = CardGroundNode(cards, color)
    override fun update(node: CardGroundNode) = node.change(cards, color)
}

internal class CardGroundNode(private var cards: ListCards, private var color: Color) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode {
    var at: LayoutCoordinates? = null
        private set
    var height = 0f
        private set
    var round = 0f
        private set

    fun change(cards: ListCards, color: Color) {
        if (cards !== this.cards) { this.cards.ground = null; cards.ground = this }
        this.cards = cards
        this.color = color
        invalidateDraw()
    }

    override fun onAttach() { cards.ground = this }

    override fun onDetach() {
        at = null
        if (cards.ground === this) cards.ground = null
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val first = at == null
        at = coordinates
        height = coordinates.size.height.toFloat()
        round = with(requireDensity()) { cards.corner.toPx() }
        // The rows heard of their places before the list knew its own.
        if (first) cards.rows.firstOrNull { it.heard }?.let(cards::placed)
    }

    override fun ContentDrawScope.draw() {
        val side = CardSide.toPx()
        clipRect {
            for (index in cards.shown.indices) cards.shown[index].let { card ->
                if (!card.moves || card.comes || card.to <= card.from || cards.surface?.under(card) == true) return@let
                drawRoundRect(color, Offset(side, card.from), Size(size.width - 2 * side, card.to - card.from), CornerRadius(minOf(round, (card.to - card.from) / 2)))
            }
        }
        drawContent()
    }
}

private data class CardRowElement(val cards: ListCards, val key: Any, val textStart: Dp, val end: Dp, val color: Color, val line: Color, val free: Boolean, val clear: Boolean) : ModifierNodeElement<CardRowNode>() {
    override fun create() = CardRowNode(cards, key, this.textStart, end, color, line, free, clear)
    override fun update(node: CardRowNode) = node.change(cards, key, textStart, end, color, line, free, clear)
}

internal class CardRowNode(
    private var cards: ListCards, key: Any, private var textStart: Dp, private var end: Dp, private var color: Color, private var line: Color, private var free: Boolean, private var clear: Boolean,
) : CardPart() {
    var key = key
        private set
    var card: ListCards.Card? = null
    override val lies: Boolean get() = !free && card != null
    val heard get() = at != null

    /** It has a place, and [y] and [height] tell which. [was] is the one before. */
    var known = false
    var y = 0f
        private set
    var was = 0f
        private set
    var height = 0f
        private set

    /** It came from another card and is on its way into this one, as a card of its own. */
    var guest = false

    /** How far the edges of the card are from those of the row, as far as that can be seen. */
    private var above = Float.NaN
    private var below = Float.NaN
    private val path = Path()

    fun change(cards: ListCards, key: Any, textStart: Dp, end: Dp, color: Color, line: Color, free: Boolean, clear: Boolean) {
        if (cards !== this.cards || key != this.key) {
            this.cards.remove(this)
            this.cards = cards
            this.key = key
            cards.add(this)
        }
        this.textStart = textStart
        this.end = end
        this.color = color
        this.line = line
        this.free = free
        this.clear = clear
        invalidateDraw()
    }

    override fun onAttach() = cards.add(this)

    override fun onDetach() {
        super.onDetach()
        known = false
        guest = false
        above = Float.NaN
        cards.remove(this)
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        super.onGloballyPositioned(coordinates)
        cards.placed(this)
    }

    /** Reads its place in the [list]. Answers whether it is another one. */
    fun look(list: LayoutCoordinates): Boolean {
        val here = at?.takeIf { it.isAttached && list.isAttached } ?: return false
        val now = list.localPositionOf(here, Offset.Zero).y
        val high = here.size.height.toFloat()
        if (known && now == y && high == height) return false
        was = if (known) y else now
        y = now
        height = high
        return true
    }

    fun within(round: Float) {
        val card = card
        if (guest && card != null && y >= card.from - 1f && y + height <= card.to + 1f) guest = false
        val up = if (card == null || guest) 0f else (card.from - y).coerceAtLeast(-round)
        val down = if (card == null || guest) 0f else (card.to - y - height).coerceAtMost(round)
        if (up == above && down == below) return
        above = up
        below = down
        invalidateDraw()
    }

    override fun DrawScope.ground(much: Float, other: Color) {
        val surface = cards.surface?.takeIf { clear }
        val look = surface?.look?.takeIf { !it.isReleased } ?: return plain(color, much, other)
        drawRect(other)
        val canvas = drawContext.canvas
        canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = much })
        // Its light is one on the gray of the card, and would be another one on nothing.
        drawRect(color)
        translate(0f, surface.above(y)) { drawLayer(look) }
        drawRect(shine)
        canvas.restore()
    }

    override fun ContentDrawScope.draw() {
        if (!lies) return drawContent()
        val round = cards.corner.toPx()
        val side = CardSide.toPx()
        // Before its first place it is a card for itself.
        val up = if (above.isNaN()) 0f else above
        val down = if (above.isNaN()) 0f else below
        fun ContentDrawScope.part() {
            if (!clear) drawRect(color)
            val seen = (down / round).coerceIn(0f, 1f)
            if (seen > 0f) {
                val hair = hair()
                val ltr = layoutDirection == LayoutDirection.Ltr
                drawLine(line, Offset((if (ltr) textStart else end).toPx(), size.height - hair / 2), Offset(size.width - (if (ltr) end else textStart).toPx(), size.height - hair / 2), hair, alpha = seen)
            }
            words()
            lit()
        }
        if (up <= -round && down >= round) return clipRect(side, 0f, size.width - side, size.height) { this@draw.part() }
        // What is far enough away to be out of sight ends straight, behind the edge of the row.
        val top = if (up <= -round) -2 * round else up
        val bottom = size.height + if (down >= round) 2 * round else down
        if (bottom <= top) return
        path.rewind()
        path.addRoundRect(RoundRect(side, top, size.width - side, bottom, CornerRadius(minOf(round, (bottom - top) / 2))))
        clipPath(path) { clipRect(side, 0f, size.width - side, size.height) { this@draw.part() } }
    }
}
