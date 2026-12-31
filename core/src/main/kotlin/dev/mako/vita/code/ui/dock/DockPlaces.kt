package dev.mako.vita.code.ui.dock

import android.os.SystemClock
import android.view.View
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.CardRows
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Tab
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.hair
import dev.mako.vita.code.ui.kit.LargeText
import dev.mako.vita.code.ui.kit.RowBar
import dev.mako.vita.code.ui.kit.RowText
import dev.mako.vita.code.ui.kit.beneathGlide
import dev.mako.vita.code.ui.kit.glideOver
import dev.mako.vita.code.ui.kit.glideStop
import dev.mako.vita.code.ui.kit.glideTouch
import dev.mako.vita.code.ui.kit.isPress
import dev.mako.vita.code.ui.kit.rememberGlide
import dev.mako.vita.code.ui.motion.Passage
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.namedPress
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.tour.TourSpot
import dev.mako.vita.code.ui.tour.tourSpot
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

private val FootHeight = 52.dp
internal val SignSize = 21.dp
internal val SignStart = 18.dp
internal val SignGap = 10.dp
internal val SignEnd = 15.dp
internal val SmallStart = 17.dp
internal val SmallEnd = 14.dp
internal val HairSide = 1.dp
internal val PlusWide = 52.dp
private val LeastPanel = 286.dp

/** The capsule keeps its place, so its name grows less than the text people read. The rows it opens grow with it. */
internal const val LargestSign = 1.5f

/** A finger that rests this long means the places. */
private const val HoldMs = 220L

/** What has been there for less than this nobody has read, so a finger that lets go by then has chosen nothing. */
private const val SeenMs = 300L

/** How far the sign goes from one place to the next. */
private val SignWay = 30.dp

/** So far below the upper edge a finger is on the first of places that do not all fit. */
private val EndWay = 40.dp

/** A finger that goes over a place faster than this does not mean it. */
private const val PassMs = 24L

private data object TroubleRow

private const val Warning = Icons.Warning

/** What the rows, the capsule and a finger on either of them share. */
@Stable
private class PlacesTouch(val capsule: Capsule, val form: () -> DockForm.Places) {
    val glide get() = capsule.glide
    val current = FocusRequester()
    val sign = FocusRequester()

    /** The capsule, and the finger that slides from it, seen from its upper edge. */
    var foot: LayoutCoordinates? = null

    /** How far places that do not all fit are scrolled, and how far they were when the finger came. */
    val scroll = ScrollState(0)
    private var from = 0
    private var hand = 0f

    /** A finger begins to slide at [y]. Below places that open for it their end is what lies next to it. */
    fun slides(y: Float, opens: Boolean) {
        hand = y
        if (opens) stand(atEnd = true)
        from = if (opens) Int.MAX_VALUE else scroll.value
    }

    /** Before they open: a finger that goes up from the capsule comes to the last ones first, and everybody else reads from the top. */
    fun stand(atEnd: Boolean) {
        if (scroll.maxValue != Int.MAX_VALUE) scroll.dispatchRawDelta((if (atEnd) scroll.maxValue else 0) - scroll.value.toFloat())
    }

    /**
     * Puts the white bar under the finger, and tells whether there is a choice. On its way up to the first place the ones
     * that do not fit come by. Where they stand follows from where the finger is alone, so nothing moves while it rests.
     */
    fun over(place: Offset): Boolean {
        val foot = foot?.takeIf { it.isAttached } ?: return false
        var goes = 0f
        if (scroll.maxValue in 1 until Int.MAX_VALUE) {
            val first = with(capsule.density) { EndWay.toPx() } - capsule.rowsTall
            val begin = minOf(hand, 0f)
            val share = if (begin <= first) 1f else ((place.y - first) / (begin - first)).coerceIn(0f, 1f)
            goes = from.coerceAtMost(scroll.maxValue) * share - scroll.value
            if (goes != 0f) goes = scroll.dispatchRawDelta(goes)
        }
        // They are laid out there with the next frame.
        return glide.over(foot, place + Offset(0f, goes)) != null
    }

    fun pick(key: Any) {
        if (!capsule.opened) return
        capsule.close()
        if (key == TroubleRow) form().onTrouble() else form().onSelect(key as Int)
    }
}

/** The place one is in, and the plus. Touched, it grows into all the places, and its foot stays where it was. */
@Composable
internal fun DockPlaces(slot: DockSlot, form: DockForm.Places, front: Boolean) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val glide = rememberGlide()
    // Without pages that go along the name has a way of its own.
    val own = remember { Passage(scope, form.number(form.current), pages = false) }
    val passage = form.passage ?: own
    LaunchedEffect(own, form.current) { own.go(form.number(form.current)) }
    val capsule = remember(slot, density.density, passage, glide) { Capsule(scope, density, passage, glide).also { slot.capsule = it } }
    DisposableEffect(capsule) { onDispose { if (slot.capsule === capsule) slot.capsule = null } }
    val latest by rememberUpdatedState(form)
    val touch = remember(capsule) { PlacesTouch(capsule) { latest } }
    // Another page, a shortcut or a link has the last word.
    LaunchedEffect(front, form.current) {
        capsule.close()
        if (front) capsule.unfold()
    }
    LaunchedEffect(capsule, passage) {
        // One that is only passed on the way is not worth building.
        snapshotFlow { glide.under as? Int }.collectLatest { index ->
            if (index != null) delay(PassMs)
            passage.expect(index?.let { latest.number(it) })
        }
    }
    if (capsule.opened) LaunchedEffect(form.now().trouble) { latest.onOpen() }
    if (capsule.opened) PredictiveBackHandler { events ->
        try {
            events.collect { capsule.hold(it.progress) }
            capsule.close()
        } catch (_: CancellationException) {
            capsule.letBack()
        }
    }
    val built by remember(capsule) { derivedStateOf { capsule.touched || capsule.opened || capsule.open.value > 0f } }
    Layout(
        modifier = Modifier.then(if (capsule.opened) Modifier.focusProperties { onExit = { cancelFocusChange() } } else Modifier).focusGroup(),
        content = {
            Foot(capsule, touch, form, front)
            if (built) Rows(capsule, touch, form)
        },
    ) { parts, constraints ->
        val foot = parts[0].measure(constraints.copy(minHeight = 0))
        val rows = parts.getOrNull(1)?.measure(Constraints(maxWidth = constraints.maxWidth, maxHeight = (constraints.maxHeight - foot.height).coerceAtLeast(0)))
        capsule.foot = foot.height.toFloat()
        capsule.rowsWide = rows?.width?.toFloat() ?: 0f
        capsule.rowsTall = rows?.height?.toFloat() ?: 0f
        // A page leaves room for the capsule alone, whatever has grown out of it.
        slot.measured(foot.height)
        val high = foot.height + (rows?.height ?: 0)
        layout(constraints.maxWidth, high) {
            foot.place(0, high - foot.height)
            rows?.place((constraints.maxWidth - rows.width) / 2, 0)
        }
    }
}

/** The capsule itself. Its width is worked out while it is placed, so a name that goes or changes composes nothing. */
@Composable
private fun Foot(capsule: Capsule, touch: PlacesTouch, form: DockForm.Places, front: Boolean) {
    val colors = Vita.colors
    val density = LocalDensity.current
    val calm = Density(density.density, density.fontScale.coerceAtMost(LargestSign))
    val style = Vita.type.row.copy(fontWeight = FontWeight(600), fontSize = Vita.type.row.fontSize * (15.5f / 16f), lineHeight = 20.sp)
    val measurer = rememberTextMeasurer()
    Layout({
        // The widest name there may be still leaves the plus its room.
        PlaceSign(capsule, touch, form, front) { tab, room ->
            Sign(tab, PathParser().parsePathString(tab.icon).toPath(), measurer.measure(tab.name, style, TextOverflow.Ellipsis, softWrap = false, maxLines = 1, constraints = Constraints(maxWidth = room), density = calm))
        }
        Spacer(Modifier.background(colors.line))
        Box(Modifier.tourSpot(TourSpot.Bar).namedPress(stringResource(R.string.core_new_thread)) { capsule.close(); form.onNew() }, contentAlignment = Alignment.Center) {
            // It turns white only where it sends.
            val knob = remember(colors) { Knob(colors.accent.copy(alpha = 0f), colors.muted, Signs.plus, 40.dp, 20.dp, 7.dp) }
            Icon(Icons.Plus, Modifier.padding(end = 3.dp).dockKnob(knob), size = SignSize, color = colors.muted, stroke = 1.7f)
        }
    }) { (sign, line, plus), constraints ->
        val high = maxOf(FootHeight.roundToPx(), with(calm) { style.lineHeight.roundToPx() } + 22.dp.roundToPx())
        val wide = capsule.signWide().roundToInt().coerceAtMost(constraints.maxWidth)
        val hair = HairSide.roundToPx().coerceAtLeast(1)
        val end = PlusWide.roundToPx()
        val signOf = sign.measure(Constraints.fixed(wide, high))
        val lineOf = line.measure(Constraints.fixed(hair, 20.dp.roundToPx()))
        val plusOf = plus.measure(Constraints.fixed(end, high))
        layout(constraints.maxWidth, high) {
            val from = (constraints.maxWidth - wide - hair - end) / 2
            // Its lower edge stays, and what is in it stays in its middle.
            val down = (Folded.toPx() / 2 * capsule.fold.value).roundToInt()
            signOf.placeRelative(from, down)
            lineOf.placeRelative(from + wide, (high - lineOf.height) / 2 + down)
            plusOf.placeRelative(from + wide + hair, down)
        }
    }
}

@Composable
private fun PlaceSign(capsule: Capsule, touch: PlacesTouch, form: DockForm.Places, front: Boolean, make: (Tab, Int) -> Sign) {
    val colors = Vita.colors
    val asks = Vita.asks
    val density = LocalDensity.current
    val view = LocalView.current
    val keys = LocalInputModeManager.current
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val room = with(density) { (LocalWindowInfo.current.containerSize.width - (DockSide * 2 + SignStart + SignSize + SignGap + SignEnd + PlusWide + HairSide).roundToPx()).coerceAtLeast(0) }
    val type = Vita.type.row
    val signs = remember(form.places, room, density, type) { form.places.map { make(it, room) } }
    SideEffect { capsule.reel.show(signs.withIndex().associate { (index, sign) -> form.number(index) to sign }) }
    val waits = form.now().waits
    val trouble = form.now().trouble
    val dot by animateFloatAsState(if (waits != null) 1f else 0f, Springs.spatial(), label = "waits")
    // Who waits for the user goes before a computer that is short of breath.
    val warning by animateFloatAsState(if (trouble?.fresh == true && waits == null) 1f else 0f, Springs.spatial(), label = "trouble")
    val sunk by animateFloatAsState(if (capsule.touched) 1f else 0f, Springs.quick(), label = "touched")
    var focused by remember { mutableStateOf(false) }
    val name = form.places.getOrNull(form.current)?.name.orEmpty()
    val label = stringResource(if (capsule.opened) R.string.core_close else R.string.core_show_places)
    val stays by rememberUpdatedState(front)
    fun toggle() {
        // Another page has the bar already.
        if (!stays) return
        Haptics.press(view)
        if (capsule.opened) capsule.close() else { touch.stand(atEnd = false); capsule.show() }
    }
    // Opened by a key, the keys go on in the places, and come back here from them.
    var keyed by remember { mutableStateOf(false) }
    LaunchedEffect(capsule.opened) {
        if (!keyed) return@LaunchedEffect
        if (capsule.opened) {
            withFrameNanos { }
            touch.current.requestFocus()
        } else {
            keyed = false
            if (stays) touch.sign.requestFocus()
        }
    }
    Spacer(
        Modifier.tourSpot(TourSpot.Bar).semantics {
            contentDescription = name
            role = Role.Button
            (waits ?: trouble?.words)?.let { stateDescription = it }
            onClick(label) { toggle(); true }
        }
            .onKeyEvent { event -> event.isPress().also { if (it) { keyed = true; toggle() } } }
            .focusRequester(touch.sign).onFocusChanged { focused = it.isFocused && keys.inputMode == InputMode.Keyboard }.focusable()
            .onPlaced { touch.foot = it }
            .pointerInput(capsule, touch) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    capsule.touched = true
                    val finger = Finger(capsule, touch, view)
                    val slop = viewConfiguration.touchSlop
                    var slides = false
                    var went = false
                    var ends = false
                    var aside = false
                    try {
                        while (!ends) {
                            val event = if (!slides && !capsule.opened && !aside) withTimeoutOrNull((HoldMs - (SystemClock.uptimeMillis() - down.uptimeMillis)).coerceAtLeast(1)) { awaitPointerEvent() } else awaitPointerEvent()
                            if (event == null) {
                                // It rests.
                                slides = true
                                finger.rises(down.position)
                                continue
                            }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            val by = change.position - down.position
                            // On its way to the side, however slowly, it does not rest. It leads nowhere either.
                            aside = abs(by.x) > slop / 3 && abs(by.x) > abs(by.y)
                            if (!slides && change.pressed && !aside && by.y < -slop) {
                                slides = true
                                finger.rises(change.position)
                            }
                            // Once it has gone somewhere it counts all the way back, too.
                            if (slides && by.getDistance() > slop) went = true
                            if (went) finger.slide(change.position)
                            change.consume()
                            if (!change.pressed) {
                                ends = true
                                val on = change.position.x in 0f..size.width.toFloat() && change.position.y in 0f..size.height.toFloat()
                                if (slides) finger.letSlide(true) else if (on || capsule.opened && by.y > slop) toggle()
                            }
                        }
                    } finally {
                        if (!ends && slides) finger.letSlide(false)
                        capsule.touched = false
                    }
                }
            }
            .graphicsLayer {
                scaleX = 1f - 0.035f * sunk
                scaleY = scaleX
            }
            .drawBehind {
                val fold = capsule.fold.value
                if (focused) drawRoundRect(colors.ink, Offset(6.dp.toPx(), 6.dp.toPx()), size.copy(size.width - 10.dp.toPx(), size.height - 12.dp.toPx()), CornerRadius(20.dp.toPx()), alpha = 0.1f)
                val start = lerp(SignStart.toPx(), SmallStart.toPx(), fold)
                capsule.reel.each { sign, away -> sign(sign, away, start, fold, ltr, colors.ink) }
                // It belongs to the sign, and goes and comes with it.
                var near = 0f
                capsule.reel.each { _, away -> near = maxOf(near, 1f - abs(away) * 2f) }
                val point = maxOf(dot, warning) * near
                if (point > 0f) {
                    val x = start + SignSize.toPx() - 0.5.dp.toPx()
                    val at = Offset(if (ltr) x else size.width - x, (size.height - SignSize.toPx()) / 2 + 1.dp.toPx())
                    drawCircle(colors.sheet, 5.5.dp.toPx() * point, at)
                    drawCircle(if (dot >= warning) asks else colors.amber, 3.5.dp.toPx() * point, at)
                }
            },
    )
}

/** One sign, [away] from its place in signs. It fades as it goes, so two of them never lie on each other. */
private fun DrawScope.sign(sign: Sign, away: Float, start: Float, fold: Float, ltr: Boolean, ink: Color) {
    val seen = (1f - abs(away) * 2f).coerceIn(0f, 1f)
    if (seen <= 0f) return
    val icon = SignSize.toPx()
    val from = start + away * SignWay.toPx()
    val top = (size.height - icon) / 2
    translate(if (ltr) from else size.width - from - icon, top) {
        scale(icon / 24f, Offset.Zero) { drawPath(sign.icon, ink, alpha = seen, style = Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
    }
    val named = seen * (1f - fold * 2.4f).coerceIn(0f, 1f)
    if (named <= 0f) return
    val x = from + icon + SignGap.toPx()
    drawText(sign.name, ink, Offset(if (ltr) x else size.width - x - sign.name.size.width, (size.height - sign.name.size.height) / 2f), named)
}

/** One finger on the capsule that opens the places and goes on in them. Only what it chooses there changes the page. */
private class Finger(private val capsule: Capsule, private val touch: PlacesTouch, private val view: View) {
    private var entered = false

    /** When it has opened them itself. */
    private var opened: Long? = null

    fun rises(place: Offset) {
        touch.slides(place.y, opens = !capsule.opened)
        if (capsule.opened) return
        opened = SystemClock.uptimeMillis()
        Haptics.tick(view)
        capsule.show()
    }

    fun slide(place: Offset) {
        if (touch.over(place)) entered = true
    }

    /**
     * One movement: beside the places it leads back to where it began. One that never left the capsule leaves them open,
     * and so does a quick pull upwards.
     */
    fun letSlide(choose: Boolean) {
        val quick = choose && opened.let { it != null && SystemClock.uptimeMillis() - it < SeenMs }
        val key = touch.glide.under.takeIf { choose && !quick }
        if (key != null) {
            touch.pick(key)
            touch.glide.settle()
        } else {
            touch.glide.touch(null)
            if (!quick && entered || !choose) capsule.close()
        }
    }
}

/** All places with what is there now, and the line above the foot. */
@Composable
private fun Rows(capsule: Capsule, touch: PlacesTouch, form: DockForm.Places) {
    val colors = Vita.colors
    val glide = touch.glide
    val scroll = touch.scroll
    val title = stringResource(R.string.core_places)
    val pick = remember(touch) { { key: Any -> touch.pick(key) } }
    val now = form.now()
    Column(
        Modifier.widthIn(min = LeastPanel).width(IntrinsicSize.Max)
            .then(if (capsule.opened) Modifier.semantics { isTraversalGroup = true; paneTitle = title } else Modifier.clearAndSetSemantics { })
            .graphicsLayer { alpha = ((capsule.open.value - 0.12f) * 2.2f).coerceIn(0f, 1f) },
    ) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(scroll, enabled = scroll.maxValue > 0).padding(top = 8.dp, bottom = 4.dp)
                .glideOver(glide).glideTouch(glide, capsule.opened, inPage = scroll.maxValue in 1 until Int.MAX_VALUE, onChoose = pick),
        ) {
            // Above everything else, so that no place moves when it comes or goes.
            now.trouble?.let {
                Box(Modifier.fillMaxWidth().padding(bottom = 4.dp).beneathGlide(glide) { drawLine(colors.line, Offset(0f, size.height), Offset(size.width, size.height), hair()) }.padding(bottom = 4.dp)) {
                    PlaceRow(it.words, Warning, null, touch, TroubleRow, false, Modifier.semantics { role = Role.Button }, colors.amber, Vita.type.value)
                }
            }
            val row = @Composable { index: Int ->
                val tab = form.places[index]
                val on = index == form.current
                PlaceRow(
                    tab.name, tab.icon, now.places.getOrNull(index), touch, index, on,
                    Modifier.then(if (on) Modifier.focusRequester(touch.current) else Modifier).semantics { role = Role.Tab; selected = on },
                )
            }
            val (apart, together) = form.places.indices.partition { form.places[it].apart }
            Column(Modifier.selectableGroup()) {
                CardRows(Modifier, RowText, glide) { together.forEach { row(it) } }
                // It is about the app and not about the work, so a whole line parts it from the others.
                apart.forEach { Box(Modifier.fillMaxWidth().padding(top = 4.dp).beneathGlide(glide) { drawLine(colors.line, Offset.Zero, Offset(size.width, 0f), hair()) }.padding(top = 4.dp)) { row(it) } }
            }
        }
        Spacer(Modifier.fillMaxWidth().height(0.75.dp).background(colors.line))
    }
}

@Composable
private fun PlaceRow(name: String, icon: String, now: PlaceNow?, touch: PlacesTouch, key: Any, chosen: Boolean, modifier: Modifier, tint: Color = Vita.colors.muted, style: TextStyle = Vita.type.row) {
    val colors = Vita.colors
    val keys = LocalInputModeManager.current
    val glide = touch.glide
    val large = LocalDensity.current.fontScale >= LargeText
    Layout(
        {
            Icon(icon, size = 20.dp, color = tint, stroke = 1.7f)
            Text(name, style, maxLines = 2)
            if (now != null) Text(
                now.words, Vita.type.value,
                color = when (now.tone) { NowTone.Plain -> colors.muted; NowTone.Waits -> Vita.asks; NowTone.Wrong -> colors.rose }, maxLines = 2,
            )
        },
        modifier.cardRow(RowText).fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = name
                if (now != null) stateDescription = now.words
                onClick { touch.pick(key); true }
            }
            .onKeyEvent { event -> event.isPress().also { if (it) touch.pick(key) } }
            .onFocusChanged {
                if (keys.inputMode != InputMode.Keyboard) return@onFocusChanged
                if (it.isFocused) glide.touch(key) else if (glide.under == key) glide.touch(null)
            }
            .focusable()
            .padding(horizontal = RowBar).glideStop(glide, key, chosen).padding(horizontal = RowText - RowBar)
            // One thing for a screen reader: a node of the words would take the value away from the row.
            .clearAndSetSemantics { },
    ) { parts, constraints ->
        val gap = 16.dp.roundToPx()
        val from = 32.dp.roundToPx()
        val named = parts[1].maxIntrinsicWidth(Constraints.Infinity)
        val valued = parts.getOrNull(2)?.maxIntrinsicWidth(Constraints.Infinity) ?: 0
        val wants = from + named + if (valued == 0) 0 else gap + valued
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else wants
        // With large text, or where both do not fit beside each other, the value stands under the name.
        val under = valued > 0 && (wants > width || large && wants > width - gap)
        val iconOf = parts[0].measure(Constraints())
        val nameOf = parts[1].measure(Constraints(maxWidth = (width - from - if (under || valued == 0) 0 else gap + valued).coerceAtLeast(0)))
        val valueOf = parts.getOrNull(2)?.measure(Constraints(maxWidth = (width - from).coerceAtLeast(0)))
        val words = nameOf.height + if (under) valueOf!!.height + 2.dp.roundToPx() else 0
        val high = maxOf(50.dp.roundToPx(), words + 20.dp.roundToPx())
        layout(width, high) {
            iconOf.placeRelative(0, (high - iconOf.height) / 2)
            val top = (high - words) / 2
            nameOf.placeRelative(from, top)
            if (under) valueOf!!.placeRelative(from, top + words - valueOf.height) else valueOf?.placeRelative(width - valueOf.width, (high - valueOf.height) / 2)
        }
    }
}
