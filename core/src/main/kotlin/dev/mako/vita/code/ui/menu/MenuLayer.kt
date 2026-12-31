package dev.mako.vita.code.ui.menu

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.kit.Facts
import dev.mako.vita.code.ui.kit.Glide
import dev.mako.vita.code.ui.kit.RowText
import dev.mako.vita.code.ui.kit.frames
import dev.mako.vita.code.ui.kit.glideOver
import dev.mako.vita.code.ui.kit.glideTouch
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private val MenuCorner = 30.dp

/** So far on the way the words of the row are gone, and what only the menu says begins to come. */
private const val HandOver = 0.3f

/** The surface of an open menu over the dimmed page. Only its edges move. What is on it is laid out once. */
@Composable
internal fun MenuLayer(open: OpenMenu, onGone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val colors = Vita.colors
    if (open.levels.isEmpty()) open.levels += remember { Level(null, open.menu.groups, Glide(scope, view)) }

    fun close() {
        if (open.closing) return
        open.closing = true
        open.ask(null)
        // At once, so that a sheet or a page this has opened finds the focus where it was.
        open.keys?.requestFocus()
        scope.launch {
            open.rise.animateTo(0f, Springs.settle())
            onGone()
        }
    }
    fun deeper(entry: Entry, groups: List<List<Entry>>) {
        while (open.levels.size > open.aim + 1) open.levels.removeAt(open.levels.lastIndex)
        open.levels[open.aim].led = entry
        val surface = open.surface
        val from = open.levels[open.aim].names[entry]?.takeIf { it.isAttached && surface?.isAttached == true }?.let { surface!!.localBoundingBoxOf(it, clipBounds = false) }
        open.levels += Level(entry, groups, Glide(scope, view)).also { it.from = from }
        open.aim++
        scope.launch { open.depth.animateTo(open.aim.toFloat(), Springs.spatial()) }
    }
    fun back() {
        if (open.closing) return
        if (open.asking != null) {
            open.ask(null)
        } else if (open.aim > 0) {
            open.aim--
            scope.launch {
                open.depth.animateTo(open.aim.toFloat(), Springs.spatial())
                while (open.levels.size > open.aim + 1) open.levels.removeAt(open.levels.lastIndex)
            }
        } else {
            close()
        }
    }
    fun pick(entry: Entry) {
        if (open.closing || open.confirmed != null || !entry.enabled) return
        open.ask(null)
        when (entry) {
            is Act -> {
                entry.run()
                if (entry.done == null) close() else {
                    open.confirmed = entry
                    open.levels[open.aim].play(entry).play()
                    scope.launch { delay(420); close() }
                }
            }
            is Page -> deeper(entry, entry.groups())
            is Panel -> deeper(entry, emptyList())
            is Ask -> { open.levels[open.aim].led = entry; open.ask(entry) }
        }
    }
    SideEffect {
        open.pick = { pick(it) }
        open.back = { back() }
        open.close = { close() }
    }
    DisposableEffect(open) { onDispose { open.ask(null) } }
    // What had the focus may go away, such as a figure that was typed.
    var lost by remember { mutableIntStateOf(0) }
    var focused by remember { mutableStateOf(false) }
    if (open.keys != null) LaunchedEffect(open.aim, open.asking, lost, open.menu) {
        repeat(2) { withFrameNanos { } }
        if (open.closing) return@LaunchedEffect
        if (open.asking != null) { open.answers.requestFocus(); return@LaunchedEffect }
        val level = open.levels[open.aim]
        val led = level.led.also { level.led = null }
        if (led == null || !level.place(led).requestFocus(FocusDirection.Enter)) level.first.requestFocus(FocusDirection.Enter) || level.whole.requestFocus(FocusDirection.Enter)
    }
    val graphics = LocalGraphicsContext.current
    remember(open) { open.origin?.lend(graphics) }
    SideEffect {
        if (open.closing || open.origin?.taken != false) return@SideEffect
        open.origin.taken = true
        // The row hears of it before this frame is drawn, so that the menu does not come a frame before what it takes over.
        Snapshot.sendApplyNotifications()
    }
    LaunchedEffect(open) { open.rise.animateTo(1f, Springs.spatial()) }
    PredictiveBackHandler(enabled = !open.closing) { events ->
        val deep = open.aim > 0
        try {
            events.collect { if (open.closing || open.asking != null) Unit else if (deep) open.depth.snapTo(open.aim - it.progress * 0.3f) else open.rise.snapTo(1f - it.progress * 0.22f) }
            back()
        } catch (_: CancellationException) {
            // It may have closed by itself while the finger was on its way.
            if (!open.closing) scope.launch { if (deep) open.depth.animateTo(open.aim.toFloat(), Springs.spatial()) else open.rise.animateTo(1f, Springs.spatial()) }
        }
    }

    val insets = WindowInsets.safeDrawing
    val origin = open.origin
    val density = LocalDensity.current
    // A menu sends the keyboard away, and what it grew out of may have stood on that. It comes along until both have come to rest.
    LaunchedEffect(open, density) {
        snapshotFlow { insets.getBottom(density) }.drop(1).collectLatest {
            var still = 0
            while (still < 12) withFrameNanos { still = if (open.follow()) 0 else still + 1 }
        }
    }
    Box(
        Modifier.fillMaxSize().onPlaced { open.host = it }
            .onPreviewKeyEvent { open.leaves(it) || open.ofBefore(it) }
            .onFocusChanged { if (focused && !it.hasFocus) lost++; focused = it.hasFocus }
            .focusProperties { onExit = { if (!open.closing) cancelFocusChange() } }.focusGroup()
            .drawBehind { drawRect(colors.ground, alpha = 0.7f * open.rise.value.coerceIn(0f, 1f)) }
            .then(if (open.closing) Modifier else Modifier.pointerInput(open) { detectTapGestures { open.back.let { if (open.aim > 0 || open.asking != null) close() else it() } } })
            .layout { measurable, constraints ->
                val edge = 8.dp.toPx()
                open.side = origin?.side?.toPx() ?: 0f
                open.roomTop = insets.getTop(this) + edge
                open.roomBottom = constraints.maxHeight - insets.getBottom(this) - edge
                val placed = measurable.measure(constraints)
                layout(placed.width, placed.height) { placed.place(0, 0) }
            },
        contentAlignment = AbsoluteAlignment.TopLeft,
    ) {
        Layout(
            { open.levels.forEachIndexed { index, level -> key(level) { LevelView(open, level, index, { back() }, { close() }) } } },
            Modifier.graphicsLayer {
                open.measure()
                val t = open.rise.value.coerceIn(0f, 1f)
                translationX = open.left
                translationY = open.top
                clip = true
                shape = Window(open.right - open.left, open.bottom - open.top, lerp((origin?.corner ?: MenuCorner).toPx(), MenuCorner.toPx(), t))
                shadowElevation = 30.dp.toPx() * t
                // What is gone can't be closed into.
                if (origin?.place == null || origin.bare) alpha = (t * 2.5f).coerceIn(0f, 1f)
            }.drawWithContent { if (open.shows) drawContent() }.onPlaced { open.surface = it }.pointerInput(open) { detectTapGestures { } }.drawBehind {
                val t = open.rise.value.coerceIn(0f, 1f)
                // It goes over from what the row lies on, whatever that is.
                val much = open.much
                origin?.card?.takeIf { much > 0f }?.let { with(it) { ground(much, colors.sheet) } } ?: drawRect(lerp(colors.sheet, colors.raised, much))
                val rest = origin?.picture?.takeIf { !it.isReleased } ?: return@drawBehind
                val words = (1f - t / HandOver).coerceIn(0f, 1f)
                if (words <= 0f) return@drawBehind
                with(open) { lit(words) { scale(open.settled, open.middle) { translate(-open.side) { drawLayer(rest) } } } }
            }.drawWithContent { if (open.settled == 1f) drawContent() else scale(open.settled, open.middle) { this@drawWithContent.drawContent() } },
        ) { measurables, constraints ->
            val margin = 12.dp.roundToPx()
            val anchor = open.anchor()
            val room = constraints.maxWidth - margin * 2
            // On a phone a menu that belongs to something as wide as the page has the edges of the bar.
            val whole = anchor != null && constraints.maxWidth < 600.dp.roundToPx() && anchor.width >= constraints.maxWidth * 2 / 3f
            val wide = if (whole) room else minOf(anchor?.width?.toInt()?.takeIf { it >= 280.dp.roundToPx() } ?: room, room, 400.dp.roundToPx())
            val left = if (whole) margin.toFloat() else if (anchor == null) (constraints.maxWidth - wide) / 2f else if (layoutDirection == LayoutDirection.Ltr) anchor.left else anchor.right - wide
            open.wide = wide.toFloat()
            open.start = left.coerceIn(margin.toFloat(), maxOf(margin, constraints.maxWidth - margin - wide).toFloat())
            val pages = measurables.map { it.measure(Constraints(minWidth = wide, maxWidth = wide, maxHeight = (open.roomBottom - open.roomTop).toInt().coerceAtLeast(0))) }
            pages.forEachIndexed { index, page -> open.levels.getOrNull(index)?.let { level -> level.high = page.height; if (level.tall.at == 0f) level.tall.jump(page.height.toFloat()) } }
            layout(wide, pages.maxOf { it.height }) { pages.forEach { it.place(0, 0) } }
        }
    }
}

/** The part of the surface that can be seen, from its upper left corner. */
private class Window(private val wide: Float, private val high: Float, private val corner: Float) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: LayoutDirection, density: androidx.compose.ui.unit.Density) =
        androidx.compose.ui.graphics.Outline.Rounded(androidx.compose.ui.geometry.RoundRect(0f, 0f, wide, high.coerceAtLeast(0f), androidx.compose.ui.geometry.CornerRadius(corner)))
}

@Composable
private fun LevelView(open: OpenMenu, level: Level, index: Int, onBack: () -> Unit, close: () -> Unit) {
    val front = index == open.aim && !open.closing
    val panel = level.entry as? Panel
    val title = panel?.title?.value ?: level.entry?.name ?: open.menu.head.title
    val density = LocalDensity.current
    LaunchedEffect(level.high, level) { frames { level.tall.step(level.high.toFloat(), 26f, it, 0.3f) } }
    // The icon under a finger that stays moves once. One that only passes leaves them all quiet.
    if (front) LaunchedEffect(level) { snapshotFlow { level.glide.under }.collectLatest { if (it is Entry) { delay(70); level.play(it).play() } } }
    // A finger that slides to the end of a long menu pulls the rest into view.
    if (front && open.hand != null) LaunchedEffect(level) {
        frames { seconds ->
            open.hand?.let { hand ->
                val zone = with(density) { 44.dp.toPx() }
                val over = if (hand.y > open.bottom - zone) hand.y - (open.bottom - zone) else if (hand.y < open.top + zone) hand.y - (open.top + zone) else 0f
                if (over != 0f && level.scroll.maxValue > 0) {
                    level.scroll.dispatchRawDelta(over * 9f * seconds)
                    open.slide(hand)
                }
            }
            open.hand == null
        }
    }
    // One that does not fit is scrolled from anywhere. Only the finger that opened it still slides over its rows, up and down.
    val scrolls = level.scroll.maxValue in 1 until Int.MAX_VALUE
    Column(
        Modifier.then(if (front) Modifier.semantics { isTraversalGroup = true; paneTitle = title } else Modifier.clearAndSetSemantics { })
            // The pages beneath the one in front are still there.
            .focusRequester(level.whole).focusProperties { onEnter = { if (index != open.aim) cancelFocusChange() } }.focusGroup()
            .verticalScroll(level.scroll, enabled = level.scroll.maxValue > 0),
    ) {
        if (level.entry != null) BackHead(open, level, title, index, onBack) else if (open.menu.head.silent) Spacer(Modifier.height(6.dp)) else Head(open)
        Column(
            Modifier.focusRequester(level.first).focusGroup().graphicsLayer {
                alpha = open.presence(index)
                if (index > 0) translationY = 10.dp.toPx() * (index - open.depth.value).coerceIn(0f, 1f)
            }.glideOver(level.glide).glideTouch(level.glide, enabled = front && panel == null && open.menu.content == null, inPage = scrolls) { open.pick(it as Entry) },
        ) {
            val content = if (level.entry == null) open.menu.content else panel?.content
            if (content != null) return@Column content(close)
            if (index == 0) {
                open.strip.forEach { Strip(open, level, it) }
                Hint(open)
                // Tiles alone keep the distance to the edge that rows have.
                if (level.groups.all { it.isEmpty() }) Spacer(Modifier.height(8.dp))
            }
            key(if (index == 0) open.menu else level) {
                Groups(open, level, first = index > 0 || open.strip.isNotEmpty() || open.menu.head.silent)
            }
        }
    }
}

/** The chosen name, on its way from the row to the top, and the arrow that leads back. */
@Composable
private fun BackHead(open: OpenMenu, level: Level, title: String, index: Int, onBack: () -> Unit) {
    val colors = Vita.colors
    fun way() = (open.depth.value - (index - 1)).coerceIn(0f, 1f)
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 20.dp, top = 8.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(Icons.Back, stringResource(R.string.core_back), Modifier.graphicsLayer { alpha = ((way() - 0.3f) * 2f).coerceIn(0f, 1f) * (1f - (open.depth.value - index) * 3f).coerceIn(0f, 1f) }, tint = colors.muted, onClick = onBack)
        BasicText(
            title,
            Modifier.semantics { heading() }.padding(start = 2.dp).travel(open, { level.from }, end = LocalLayoutDirection.current == LayoutDirection.Rtl, middle = true, grown = { level.from?.let { from -> from.height / it } ?: 1f }, way = { way() })
                .graphicsLayer { alpha = (1f - (open.depth.value - index) * 3f).coerceIn(0f, 1f) },
            Vita.type.row, color = { lerp(colors.ink, colors.muted, way()) }, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * What the menu is about. Everything the touched thing has too starts at its place there: the picture and the
 * words grow into their new size, and only what is new comes up.
 */
@Composable
private fun Head(open: OpenMenu) {
    val head = open.menu.head
    val origin = open.origin
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
    fun way() = open.rise.value.coerceIn(0f, 1f)
    fun part(part: OriginPart): Rect? = origin?.rect(part)?.translate(-open.side, 0f)
    // What the origin does not have can only appear.
    fun Modifier.comes(part: OriginPart) = graphicsLayer { if (part(part) == null) alpha = ((way() - HandOver) * 2.4f).coerceIn(0f, 1f) }
    Column(Modifier.graphicsLayer { alpha = (1f - open.depth.value * 3f).coerceIn(0f, 1f) }) {
        Row(Modifier.fillMaxWidth().padding(start = RowText, end = RowText, top = 18.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            head.tile?.let { tile ->
                Box(Modifier.travel(open, { part(OriginPart.Tile) }, end = !ltr, grown = { high -> part(OriginPart.Tile)?.let { it.height / high } ?: 1f }, way = { way() }).comes(OriginPart.Tile).size(36.dp).drawWithContent { with(open) { lit { this@drawWithContent.drawContent() } } }) { tile() }
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                HeadTitle(open, head.title, { part(OriginPart.Title) }, Modifier.comes(OriginPart.Title), { way() })
                if (head.detail != null) BasicText(head.detail as? AnnotatedString ?: AnnotatedString(head.detail.toString()), Modifier.travel(open, { part(OriginPart.Detail) ?: part(OriginPart.Title)?.let { Rect(it.left, it.bottom, it.right, it.bottom) } }, end = !ltr, way = { way() }).comes(OriginPart.Detail).padding(top = 1.dp), Vita.type.small.copy(color = Vita.colors.muted), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            head.aside?.let { Box(Modifier.travel(open, { part(OriginPart.Aside) }, end = ltr, way = { way() }).comes(OriginPart.Aside).padding(start = 12.dp)) { it() } }
        }
        if (head.facts.isNotEmpty()) Facts(head.facts, Modifier.comes(OriginPart.Tile).padding(start = RowText, end = RowText, bottom = 18.dp))
    }
}

/**
 * The title in the weight of the list and in the weight of the head, one over the other. The heavier one
 * covers the lighter one, so on the way the words only seem to gain weight. When they break differently the
 * lighter one is gone before the other comes, and its further lines are uncovered as what stands below makes room.
 */
@Composable
private fun HeadTitle(open: OpenMenu, title: String, from: () -> Rect?, modifier: Modifier, way: () -> Float) {
    val before = Vita.type.row.let { row -> open.origin?.weight?.let { row.copy(fontWeight = it) } ?: row }
    val after = Vita.type.row.copy(fontSize = before.fontSize * GrownTitle, fontWeight = FontWeight(600), letterSpacing = before.letterSpacing * 2.2f)
    val start = remember { from() }
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val ink = Vita.colors.ink
    val quiet = open.origin?.ink?.takeIf { it != androidx.compose.ui.graphics.Color.Unspecified } ?: ink
    var ratio by remember { mutableFloatStateOf(GrownTitle) }
    var same by remember { mutableFloatStateOf(1f) }
    // As many as there were.
    val lines = with(LocalDensity.current) { ((start?.height ?: 0f) / before.lineHeight.toPx()).roundToInt().coerceAtLeast(1) }
    Layout(
        {
            BasicText(title, Modifier.semantics { heading() }.graphicsLayer {
                transformOrigin = TransformOrigin(if (ltr) 0f else 1f, 0f)
                if (start == null) return@graphicsLayer
                scaleX = lerp(1f / ratio, 1f, way())
                scaleY = lerp(1f / GrownTitle, 1f, way())
                alpha = if (same == 1f) ((way() - 0.1f) * 2.4f).coerceIn(0f, 1f) else ((way() - 0.3f) * 3f).coerceIn(0f, 1f)
                clip = same != 1f
                if (clip) shape = Above(lerp(start.height, size.height, way()))
            }, after, color = { lerp(quiet, ink, way()) }, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (start != null) BasicText(title, Modifier.clearAndSetSemantics { }.graphicsLayer {
                transformOrigin = TransformOrigin(if (ltr) 0f else 1f, 0f)
                scaleX = lerp(1f, ratio, way())
                scaleY = lerp(1f, GrownTitle, way())
                alpha = if (same == 1f) ((1f - way()) * 3f).coerceIn(0f, 1f) else (1f - way() * 3.6f).coerceIn(0f, 1f)
            }, before, color = { lerp(quiet, ink, way()) }, maxLines = lines, overflow = TextOverflow.Ellipsis)
        },
        Modifier.travel(open, from, end = !ltr, way = way).then(modifier),
    ) { measurables, constraints ->
        val heavy = measurables[0].measure(constraints.copy(minWidth = 0, minHeight = 0))
        val light = measurables.getOrNull(1)?.measure(Constraints(maxWidth = start!!.width.toInt() + 1))
        if (light != null) {
            same = if (kotlin.math.abs(heavy.height - light.height) < before.lineHeight.toPx() / 2) 1f else 0f
            ratio = if (same == 1f && heavy.height < after.lineHeight.toPx() * 1.5f && light.width > 0) heavy.width / light.width.toFloat() else GrownTitle
        }
        layout(heavy.width, heavy.height) {
            light?.placeRelative(0, 0)
            heavy.placeRelative(0, 0)
        }
    }
}

/** The upper [high] pixels. */
private class Above(private val high: Float) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: LayoutDirection, density: androidx.compose.ui.unit.Density) =
        androidx.compose.ui.graphics.Outline.Rectangle(Rect(0f, 0f, size.width, high))
}

private const val GrownTitle = 17f / 16f

/**
 * Starts at [from], given on the surface, and ends where it is laid out. [grown] tells its size at the start
 * for its own height, and [middle] keeps its middle line on the way instead of its upper edge.
 */
@Composable
private fun Modifier.travel(open: OpenMenu, from: () -> Rect?, end: Boolean = false, middle: Boolean = false, grown: ((Float) -> Float)? = null, way: () -> Float): Modifier {
    val place = remember { Placed() }
    return onPlaced { place.at = it }.graphicsLayer {
        val t = way()
        val own = place.at?.takeIf { it.isAttached } ?: return@graphicsLayer
        val surface = open.surface?.takeIf { it.isAttached } ?: return@graphicsLayer
        if (t >= 1f) return@graphicsLayer
        val start = from() ?: return@graphicsLayer
        val here = surface.localBoundingBoxOf(own, clipBounds = false)
        transformOrigin = TransformOrigin(if (end) 1f else 0f, if (middle) 0.5f else 0f)
        val scale = lerp(grown?.invoke(here.height) ?: 1f, 1f, t)
        scaleX = scale
        scaleY = scale
        translationX = (if (end) start.right - here.right else start.left - here.left) * (1f - t)
        translationY = (if (middle) start.center.y - here.center.y else start.top - here.top) * (1f - t)
    }
}

private class Placed { var at: LayoutCoordinates? = null }

/** Lies 6 dp behind the lower edge of the surface while that runs over it. */
@Composable
internal fun Modifier.uncovered(open: OpenMenu): Modifier {
    val place = remember { Placed() }
    return onPlaced { place.at = it }.graphicsLayer {
        if (open.still) return@graphicsLayer
        val own = place.at?.takeIf { it.isAttached } ?: return@graphicsLayer
        val surface = open.surface?.takeIf { it.isAttached } ?: return@graphicsLayer
        val here = surface.localBoundingBoxOf(own, clipBounds = false)
        // The surface may be worked out after this row, and its edges would be those of the last frame.
        open.measure()
        val seen = ((open.bottom - open.top - here.top) / here.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
        alpha = seen
        translationY = -6.dp.toPx() * (1f - seen)
    }
}
