package dev.mako.vita.code.ui.tour

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import dev.mako.vita.code.core.R
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.FollowUp
import dev.mako.vita.code.data.SmartFeature
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.Figures
import dev.mako.vita.code.ui.kit.floating
import dev.mako.vita.code.ui.light.GoingLight
import dev.mako.vita.code.ui.light.drawRing
import dev.mako.vita.code.ui.light.rememberLightRing
import dev.mako.vita.code.ui.light.screenCorner
import dev.mako.vita.code.ui.motion.Handover
import dev.mako.vita.code.ui.motion.LocalBelow
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.play.Feeling
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.play.PetPicture
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.strand.rememberFlow
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

private fun TourSpot.title(): Int = when (this) {
    TourSpot.Bar -> R.string.core_tour_bar
    TourSpot.Thread -> R.string.core_tour_thread
    TourSpot.Answer -> R.string.core_tour_answer
    TourSpot.Polish -> R.string.core_tour_send
    TourSpot.Send -> R.string.core_tour_follow
    TourSpot.Push -> R.string.core_tour_push
    TourSpot.Tools -> R.string.core_tour_tools
    TourSpot.Model -> R.string.core_tour_model
}
private fun TourSpot.line(rail: Boolean, polish: Boolean, followUp: FollowUp): Int = when (this) {
    TourSpot.Bar -> if (rail) R.string.core_tour_rail_line else R.string.core_tour_bar_line
    TourSpot.Thread -> R.string.core_tour_thread_line
    TourSpot.Answer -> R.string.core_tour_answer_line
    TourSpot.Polish -> if (polish) R.string.core_tour_send_line else R.string.core_tour_polish_off
    TourSpot.Send -> if (followUp == FollowUp.Queue) R.string.core_tour_queue_line else R.string.core_tour_steer_line
    TourSpot.Push -> R.string.core_tour_push_line
    TourSpot.Tools -> R.string.core_tour_tools_line
    TourSpot.Model -> R.string.core_tour_model_line
}

/** Room between what is lit and the card. */
private val Between = 20.dp
private val Side = 12.dp

/** A phone on its side has no room for a card below what is lit, so its words stand beside its buttons there. */
private val LowScreen = 480.dp
private val WideScreen = 600.dp

/** The room the small one has that sits on the card, and how much of it is above the card. */
private val PetWide = 116.dp
private val PetTall = 56.dp
private val PetOver = 47.dp

/**
 * [content] with the [tour] over it, if one runs. What it shows is lit and can be touched, everything else rests and is
 * dimmed. The light comes from the edge of the phone, runs round one thing after the other, and goes back to the edge at
 * the end. One card says what it is. Only its Next goes on, and it does so whatever stands open: nothing has to be tried,
 * and nothing has to be closed first.
 */
@Composable
fun TourHost(tour: Tour?, onNext: () -> Unit, onBack: () -> Unit, onLeave: () -> Unit, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalTour provides tour) { content() }
    var shown by remember { mutableStateOf(tour) }
    if (tour != null && shown !== tour) shown = tour
    shown?.let { one -> key(one) { Over(one, ends = tour == null, { shown = null }, onNext, onBack, onLeave) } }
}

@Composable
private fun Over(tour: Tour, ends: Boolean, onEnded: () -> Unit, onNext: () -> Unit, onBack: () -> Unit, onLeave: () -> Unit) {
    val colors = Vita.colors
    val spot = tour.spot
    val light = remember { GoingLight() }
    /** The edge of the phone, where the light comes from. */
    var whole by remember { mutableStateOf(RoundRect.Zero) }
    val view = LocalView.current
    val ring = rememberLightRing()
    val below = LocalBelow.current
    val flow = rememberFlow { below?.stay(); ring.go(it); true }
    // The bar is made up of parts, which are one thing.
    LaunchedEffect(light) { light.follow({ tour.lit()?.takeIf { whole.width > 0f }?.let { if (tour.spot == TourSpot.Bar) TourSpot.Bar else it.who } }) { ring.run(anew = false) } }
    val come = remember { Animatable(0f) }
    val out = remember { Animatable(0f) }
    LaunchedEffect(ends) {
        if (!ends) return@LaunchedEffect
        out.animateTo(1f, Springs.settle())
        onEnded()
    }
    LaunchedEffect(tour) {
        // The page of a step may only just be opening, so only what stays away puts the light out.
        snapshotFlow { !tour.aside to (tour.lit() != null) }.collectLatest { (shows, there) ->
            if (shows && !there) delay(600)
            come.animateTo(if (shows && there) 1f else 0f, Springs.settle())
        }
    }
    var corner by remember { mutableStateOf(Offset.Zero) }
    // The last one to be there goes first, so it comes again after the page of this step has brought its own.
    var late by remember(spot) { mutableStateOf(false) }
    LaunchedEffect(spot) { delay(700); late = true }
    key(spot, late) { BackHandler(!tour.aside && !ends, onBack) }
    val path = remember { Path().apply { fillType = PathFillType.EvenOdd } }
    val density = LocalDensity.current
    val edges = WindowInsets.safeDrawing
    /** What is lit, in this layout and in its own shape. */
    fun lit(): RoundRect? {
        val now = tour.lit().takeIf { !ends }
        val shape = light.now(now?.let { if (tour.spot == TourSpot.Bar) TourSpot.Bar else it.who }, now?.let { one ->
            with(density) {
                val at = one.at.translate(-corner).let { Rect(it.left + one.shape.sides.toPx(), it.top + one.shape.ends.toPx(), it.right - one.shape.sides.toPx(), it.bottom - one.shape.ends.toPx()) }
                RoundRect(at, CornerRadius(minOf(one.shape.round.toPx(), at.minDimension / 2)))
            }
        })
        return if (out.value > 0f && shape != null) lerp(shape, whole, out.value) else shape
    }
    Box(
        Modifier.fillMaxSize().then(if (ends) Modifier.clearAndSetSemantics { } else Modifier).onGloballyPositioned {
            corner = it.positionInWindow()
            whole = RoundRect(Rect(Offset.Zero, it.size.toSize()), CornerRadius(maxOf(view.screenCorner(), with(density) { 24.dp.toPx() })))
            light.begins = whole
        },
    ) {
        Spacer(
            Modifier.fillMaxSize().drawBehind {
                flow.follow()
                val much = come.value.coerceIn(0f, 1f) * (1f - out.value).coerceIn(0f, 1f)
                if (much == 0f) return@drawBehind
                path.rewind()
                path.fillType = PathFillType.EvenOdd
                path.addRect(Rect(0f, 0f, size.width, size.height))
                val at = lit()
                if (at != null) path.addRoundRect(at)
                drawPath(path, colors.shade, alpha = (if (colors.dark) 0.66f else 0.46f) * much)
                if (flow.still) ring.land()
                if (at != null) drawRing(ring, at, much, colors)
            },
        )
        if (!tour.aside && !ends) {
            // Four quiet panes around the light. A touch between them reaches the thing itself.
            Layout({ repeat(4) { Box(Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }) } }) { panes, constraints ->
                val width = constraints.maxWidth
                val height = constraints.maxHeight
                val hole = lit()?.takeIf { tour.lit() != null } ?: RoundRect(0f, height.toFloat(), 0f, height.toFloat())
                val top = hole.top.roundToInt().coerceIn(0, height)
                val foot = hole.bottom.roundToInt().coerceIn(top, height)
                val left = hole.left.roundToInt().coerceIn(0, width)
                val right = hole.right.roundToInt().coerceIn(left, width)
                val placed = listOf(width to top, left to foot - top, width - right to foot - top, width to height - foot).mapIndexed { index, (wide, high) -> panes[index].measure(Constraints.fixed(wide, high)) }
                layout(width, height) {
                    placed[0].place(0, 0)
                    placed[1].place(0, top)
                    placed[2].place(right, top)
                    placed[3].place(0, foot)
                }
            }
        }
        // It stands at the bottom, where the thumb is, or right over what is lit when that is there itself.
        var rests by remember { mutableStateOf(Offset.Unspecified) }
        var rest by remember { mutableStateOf<Animatable<Offset, AnimationVector2D>?>(null) }
        LaunchedEffect(Unit) {
            val stands = Animatable(snapshotFlow { rests }.first { it.isSpecified }, Offset.VectorConverter).also { rest = it }
            snapshotFlow { rests }.collectLatest { stands.animateTo(it, Springs.spatial()) }
        }
        val pet by LocalGraph.current.prefs.state(PlayPrefs.pet)
        val sits by animateFloatAsState(if (tour.aside) 0f else 1f, Springs.quick(), label = "pet")
        val flat = with(density) { whole.height > 0f && whole.height < LowScreen.toPx() && whole.width >= WideScreen.toPx() }
        Layout({
            Card(tour, spot, flat, onNext, onLeave)
            // Once the tour enters a chat, the composer already has the chosen pet.
            if (spot == TourSpot.Bar || spot == TourSpot.Thread || spot == TourSpot.Answer) pet?.let { chosen ->
                val feeling = if (spot == TourSpot.Answer) Feeling.Ask else Feeling.Idle
                PetPicture(chosen, Modifier.clearAndSetSemantics { }.graphicsLayer { alpha = sits }, feeling)
            }
        }, Modifier.graphicsLayer { alpha = 1f - out.value.coerceIn(0f, 1f) }) { children, constraints ->
            val side = Side.roundToPx()
            val head = edges.getTop(this) + side
            val low = constraints.maxHeight - edges.getBottom(this) - side
            val wide = (constraints.maxWidth - 2 * side).coerceAtMost((if (flat) 640.dp else 440.dp).roundToPx())
            val placed = children.first().measure(Constraints(minWidth = wide, maxWidth = wide, maxHeight = (low - head).coerceAtLeast(0)))
            val one = children.getOrNull(1)?.measure(Constraints.fixed(PetWide.roundToPx(), PetTall.roundToPx()))
            layout(constraints.maxWidth, constraints.maxHeight) {
                val lit = tour.bounds()?.translate(-corner)
                val top = lit?.let { minOf(it.top, tour.keep()?.translate(-corner)?.top ?: it.top) }
                // A rail is lit from top to bottom, and the card stands beside it.
                val tall = lit != null && lit.height > constraints.maxHeight / 2 && lit.width < constraints.maxWidth / 2
                val room = (constraints.maxWidth - placed.width - side).toFloat().coerceAtLeast(side.toFloat())
                val x = if (lit == null || tour.aside) (constraints.maxWidth - placed.width) / 2f else if (tall) (lit.right + Between.toPx()).coerceAtMost(room) else (lit.center.x - placed.width / 2).coerceIn(side.toFloat(), room)
                val over = top?.takeIf { !tall && lit.bottom + Between.toPx() > low - placed.height }?.let { it - Between.toPx() - placed.height }
                // The pet rests just above the composer. Leave its head clear on taller phones.
                val y = when {
                    tour.aside -> head.toFloat()
                    over == null || over < head -> low.toFloat() - placed.height
                    pet != null && one == null -> (over - (PetTall - Between).toPx()).coerceAtLeast(head.toFloat())
                    else -> over
                }
                rests = Offset(x, y + placed.height)
                tour.head = head + corner.y
                tour.free = low - placed.height - Between.toPx() + corner.y
                val at = rest?.value ?: rests
                val stands = at.y.roundToInt() - placed.height
                placed.place(at.x.roundToInt(), stands)
                val sit = stands - PetOver.roundToPx()
                // It never sits on what is lit, and stays away where it has no room.
                if (one != null && sit >= edges.getTop(this@Layout) && (lit == null || lit.bottom <= sit + 9.dp.toPx() || lit.top >= stands)) one.place(at.x.roundToInt() + if (layoutDirection == LayoutDirection.Ltr) placed.width - one.width - 32.dp.roundToPx() else 32.dp.roundToPx(), sit)
            }
        }
    }
}

@Composable
private fun Card(tour: Tour, spot: TourSpot, flat: Boolean, onNext: () -> Unit, onLeave: () -> Unit) {
    val colors = Vita.colors
    val shape = RoundedCornerShape(30.dp)
    val number = spot.ordinal + 1
    val before = remember { intArrayOf(number) }
    val up = number >= before[0]
    before[0] = number
    val prefs = LocalGraph.current.prefs
    val help by prefs.state(DevicePrefs.writingHelp)
    val followUp by prefs.state(DevicePrefs.followUp)
    val polish = help.allows(SmartFeature.Polish)
    val title = stringResource(spot.title())
    val leave = stringResource(R.string.core_tour_leave)
    // Let the scroll container handle drags. Consuming even tiny moves here
    // cancels taps on the buttons before the finger comes up.
    val place = Modifier.floating(shape).semantics { isTraversalGroup = true; paneTitle = title }
        .verticalScroll(rememberScrollState())
        .padding(start = 24.dp, end = 16.dp, top = 12.dp, bottom = 12.dp)
    val words = @Composable { modifier: Modifier ->
        AnimatedVisibility(!tour.aside, modifier, enter = expandVertically(Springs.spatial(), Alignment.Top) + fadeIn(Springs.quick()), exit = shrinkVertically(Springs.spatial(), Alignment.Top) + fadeOut(Springs.quick())) { AnimatedContent(spot, transitionSpec = { Words.come.togetherWith(Words.leave) }, label = "tour") { shown ->
            Column(Modifier.fillMaxWidth().padding(end = 8.dp, top = if (flat) 0.dp else 8.dp, bottom = if (flat) 0.dp else 8.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(if (flat) 2.dp else 6.dp)) {
                Text(stringResource(shown.title()), Vita.type.title, Modifier.semantics { heading() })
                val demo = if (shown == TourSpot.Polish) tour.rewrite else null
                val rewritten = demo?.undo == true
                val instruction = if (rewritten) R.string.core_tour_polished else shown.line(tour.rail, polish, followUp)
                Text(stringResource(instruction), Vita.type.body.copy(lineBreak = LineBreak.Heading), color = colors.muted)
                if (shown == TourSpot.Polish) {
                    Button(
                        stringResource(if (rewritten) R.string.core_tour_restore else R.string.core_tour_try),
                        tone = Tone.Quiet, enabled = demo != null,
                    ) { demo?.perform?.invoke() }
                }
            }
        } }
    }
    val buttons = @Composable { modifier: Modifier ->
        FlowRow(modifier, itemVerticalAlignment = Alignment.CenterVertically) {
            Figures(stringResource(R.string.core_tour_count, number, TourSpot.entries.size), Vita.type.small, up = up, color = colors.muted, align = Alignment.Start)
            Box(if (flat) Modifier else Modifier.weight(1f)) {
                Box(Modifier.press(onClick = onLeave).heightIn(min = 48.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) { Text(leave, Vita.type.label) }
            }
            Button(stringResource(if (number == TourSpot.entries.size) R.string.core_tour_done else R.string.core_tour_next), onClick = onNext)
        }
    }
    if (flat) Row(place, Arrangement.End, Alignment.CenterVertically) {
        words(Modifier.weight(1f))
        buttons(Modifier)
    } else Column(place) {
        words(Modifier)
        buttons(Modifier.fillMaxWidth())
    }
}

private val Words = Handover()
