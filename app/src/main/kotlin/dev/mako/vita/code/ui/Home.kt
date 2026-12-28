package dev.mako.vita.code.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import dev.mako.vita.code.ui.motion.Solid
import dev.mako.vita.code.R
import dev.mako.vita.code.ui.chats.LocalChatsBeside
import dev.mako.vita.code.composer.LocalWaitingChats
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.DockHost
import dev.mako.vita.code.ui.dock.RestingDock
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.motion.goesWith
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal const val ListIcon = Icons.List

/** The lists and what they open, laid out for the room there is. Folding or turning moves the same screens. */
@Composable
fun Home(workspace: Workspace, hinge: Dp?) {
    val hero = remember(workspace) { Hero(workspace.passage) }
    CompositionLocalProvider(LocalHero provides hero) { Rooms(workspace, hinge) }
}

@Composable
private fun Rooms(workspace: Workspace, hinge: Dp?) {
    val places = rememberPlaces(workspace)
    SideEffect { workspace.places = places }
    val shown by rememberUpdatedState(places)
    val (listPart, mainPart, sidePart) = remember { List(3) { KeyPart() } }
    val lists = remember(workspace) {
        movableContentOf { covered: () -> Boolean ->
            CompositionLocalProvider(
                LocalNavigator provides workspace.fromList,
                LocalHomeFrame provides workspace.frame,
                LocalKeyPart provides listPart,
                LocalOpenRoute provides { if (workspace.room.panes) workspace.main.layers.firstOrNull()?.screen else null },
            ) { Shell(workspace, shown, covered) }
        }
    }
    val mainPane = remember(workspace) { workspace.paneOf(workspace.main) }
    val sidePane = remember(workspace) { workspace.paneOf(workspace.side) }
    val detail = remember(workspace) {
        movableContentOf {
            CompositionLocalProvider(LocalNavigator provides workspace.fromMain, LocalBesideList provides workspace::besideList, LocalPane provides mainPane, LocalKeyPart provides mainPart, LocalChatsBeside provides workspace.chats.takeIf { !workspace.room.panes }) {
                DockHost(workspace.main, returns = LocalWaitingChats.current, returnsAtRoot = workspace.listReturns) { StageHost(workspace.main, root = { covered -> if (workspace.room.panes || workspace.listAfloat) Nothing(workspace) else lists(covered) }) { OverPlaces(workspace, shown, it) { Destination(workspace, workspace.main, it) } } }
            }
        }
    }
    LaunchedEffect(workspace) { snapshotFlow { workspace.main.top is Route.Thread }.collect { if (!it) workspace.chats.leave() } }
    // The panes sit inside the window, so growing screens need to know where their own corner is.
    @Composable fun Modifier.mainPane() = keyPart(mainPart).onGloballyPositioned { workspace.mainAt = it.positionInRoot() }.clipToBounds()

    if (!workspace.room.rail) {
        Box(Modifier.fillMaxSize().mainPane()) { detail() }
        return
    }
    val here = workspace.place
    val current = places.indexOf(here).coerceAtLeast(0)
    val rail = @Composable {
        val graph = LocalGraph.current
        // Only beside one page. Beside panes they lie over all of it.
        val inSettings = !workspace.room.panes && workspace.main.layers.any { !it.leaving && it.screen.ofSettings }
        NavRail(
            places.map { it.tab() }, current, inSettings,
            onNew = { workspace.fromList.open(workspace.newTask(graph), it, it.height * 0.32f) },
            onSettings = { workspace.fromList.open(Route.Settings()) },
            foot = {
                // Only here while the list is away. On screen, the list has a button of its own.
                val away = if (workspace.room.panes && !workspace.listCrowded) !workspace.listShown && !workspace.listAlone && workspace.main.top != null else workspace.listCrowded && !workspace.listOver
                if (away && !inSettings) IconButton(ListIcon, stringResource(R.string.app_show_list), onClick = workspace::toggleList)
            },
        ) { chosen ->
            // Touching the place you are in puts its list away and brings it back.
            if (inSettings) workspace.goTo(places[chosen]) else if (chosen == current) workspace.chooseAgain() else workspace.choose(places[chosen])
        }
    }
    // A screen that closes, or gives way to one that belongs in its place, takes its size with it.
    LaunchedEffect(workspace) {
        snapshotFlow { workspace.grown != null && !mainPane.grown && !sidePane.grown }.collect { if (it) workspace.shrink() }
    }
    // Taken from the window and not measured: Compose fails now and then when screens move into something composed while measuring.
    val maxWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val dip = remember { Animatable(1f) }
    val focus = remember(workspace) { PaneFocus() }
    Box(Modifier.fillMaxSize()) {
        if (!workspace.room.panes) {
            rail()
            PaneBox(maxWidth, RailWidth, maxWidth - RailWidth, mainPane.grown, workspace.listOver) { Box(Modifier.fillMaxSize().mainPane()) { detail() } }
            ListOver(workspace, maxWidth, true, listPart) { lists { false } }
        } else {
            val alone = divided(workspace, dip)
            // After folding there is a moment with the new width and still the old panes, until the workspace has heard of it.
            val panes = PaneWidths(maxWidth, hinge, companion = workspace.side.layers.isNotEmpty() && workspace.room == Room.Three, listWanted = workspace.listShown || workspace.main.top == null)
            val listWidth = panes.list
            val sideOpen = panes.sideOpen
            // The list steps aside before the conversation gets too narrow to read.
            val listFits = panes.listFits
            val free = { workspace.main.top is Route.Thread && workspace.over.top == null && !workspace.sheets.open }
            KeysReturn(focus, PanePart.Side, sideOpen && workspace.side.top != null, free)
            KeysReturn(focus, PanePart.List, alone || listFits, free)
            SideEffect { workspace.listVisible = listFits && !alone }
            // One wave for the whole window. It runs out before the pane beside it, instead of being cut off by it, and is on its way before that comes.
            val far = animateFloatAsState(if (workspace.listAloneNow) 1f else 0f, Springs.settle(), label = "wave")
            if (alone || listFits) Backdrop(here, true, Modifier.width(maxWidth).fadeRight(Vita.colors.ground, RailWidth + listWidth) { far.value }) { far.value == 1f }
            Row(Modifier.fillMaxSize()) {
                rail()
                if (alone || listFits) Box((if (alone) Modifier.weight(1f) else Modifier.width(listWidth)).fillMaxHeight().keysIn(focus, PanePart.List).keyPart(listPart).clipToBounds().graphicsLayer { alpha = dip.value }) {
                    Solid({ dip.value == 1f }) { if (alone) ListWithBar(workspace) { lists { false } } else lists { false } }
                }
            }
            if (!alone) {
                val sideWidth = panes.side(workspace.sideShare)
                PaneBox(maxWidth, panes.start + PaneGap, panes.main(workspace.sideShare), mainPane.grown, workspace.listOver, comes = true) { Box(Modifier.fillMaxSize().keysIn(focus, PanePart.Main).mainPane()) { detail() } }
                if (sideOpen) {
                    PaneBox(maxWidth, maxWidth - sideWidth + PaneGap, sideWidth - PaneGap, sidePane.grown, workspace.listOver) {
                        Box(Modifier.fillMaxSize().keysIn(focus, PanePart.Side).keyPart(sidePart).onGloballyPositioned { workspace.sideAt = it.positionInRoot() }.clipToBounds()) {
                            CompositionLocalProvider(LocalNavigator provides workspace.fromSide, LocalPane provides sidePane, LocalKeyPart provides sidePart) {
                                DockHost(workspace.side, returns = LocalWaitingChats.current) { StageHost(workspace.side, root = {}) { Destination(workspace, workspace.side, it) } }
                            }
                        }
                    }
                    if (!sidePane.grown && !mainPane.grown) Handle(workspace, panes, Modifier.offset(x = maxWidth - sideWidth))
                }
                ListOver(workspace, maxWidth, !listFits, listPart) { lists { false } }
            }
        }
        // Made when it is needed, so it comes before the handlers of the screens beneath.
        if (mainPane.grown || sidePane.grown) BackHandler { workspace.shrink() }
        if (workspace.listOver) BackHandler { workspace.closeList() }
    }
}

/** The list over the page, for a window that has no room for both. It slides out from behind the rail. */
@Composable
private fun ListOver(workspace: Workspace, maxWidth: Dp, free: Boolean, part: KeyPart, list: @Composable () -> Unit) {
    val out = remember { Animatable(0f) }
    val crowded = workspace.listCrowded
    LaunchedEffect(workspace.listOver, crowded) {
        // With the page gone the list has its own place again, and what lies here vanishes.
        if (!crowded) {
            workspace.closeList()
            out.snapTo(0f)
        } else {
            if (workspace.listOver) workspace.listMoving = true
            out.animateTo(if (workspace.listOver) 1f else 0f, Springs.spatial())
        }
        workspace.listMoving = workspace.listOver
    }
    if (!free || !workspace.listAfloat) return
    val colors = Vita.colors
    val room = maxWidth - RailWidth
    val close = stringResource(R.string.app_hide_list)
    val shade = colors.shade
    Box(Modifier.zIndex(2f).offset(x = RailWidth).width(room).fillMaxHeight().clipToBounds()) {
        Box(
            Modifier.fillMaxSize().drawBehind { drawRect(shade, alpha = 0.42f * out.value.coerceIn(0f, 1f)) }
                .clickable(remember { MutableInteractionSource() }, null, onClickLabel = close) { workspace.closeList() }.semantics { contentDescription = close },
        )
        Box(
            Modifier.width(minOf(380.dp, room - 72.dp)).fillMaxHeight().keyPart(part).graphicsLayer {
                translationX = (out.value - 1f) * size.width
                shape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp)
                clip = true
            }.background(colors.ground),
        ) { ListWithBar(workspace, list) }
    }
}

private val Workspace.listReturns get() = !frame.busy || place != Place.Home

/** With the rail, a list that fills or covers the page has no other bar. */
@Composable
private fun ListWithBar(workspace: Workspace, content: @Composable () -> Unit) {
    val waiting = LocalWaitingChats.current
    if (waiting.isEmpty()) return content()
    val list = rememberStage<Unit>()
    DockHost(list, returns = waiting, returnsAtRoot = workspace.listReturns) {
        StageHost(list, root = { RestingDock(DockForm.Hidden); content() }) {}
    }
}

/**
 * A place in the window that its screen can outgrow. The screen is laid out once for the whole window
 * and uncovered from its place outwards, so nothing heavy in it is measured again on the way.
 */
@Composable
private fun PaneBox(maxWidth: Dp, start: Dp, width: Dp, grown: Boolean, behind: Boolean = false, comes: Boolean = false, content: @Composable () -> Unit) {
    val cover = remember { Animatable(if (grown) 1f else 0f) }
    LaunchedEffect(grown) { cover.animateTo(if (grown) 1f else 0f, Springs.spatial()) }
    // Home gives up half of the window for it, so it does not just stand there.
    val come = remember { Animatable(if (comes) 0f else 1f) }
    LaunchedEffect(Unit) { come.animateTo(1f, Springs.spatial()) }
    val large by remember { derivedStateOf { cover.value > 0f } }
    val whole = grown || large
    val ground = Vita.colors.ground
    Box(
        Modifier.zIndex(if (whole) 1f else 0f).offset(x = if (whole) 0.dp else start).width(if (whole) maxWidth else width).fillMaxHeight()
            .graphicsLayer {
                alpha = come.value.coerceIn(0f, 1f)
                translationX = (1f - come.value) * 32.dp.toPx()
                if (!whole) return@graphicsLayer
                clip = true
                shape = Uncovered(start.toPx(), (start + width).toPx(), cover.value.coerceIn(0f, 1f))
            }
            .drawBehind { if (whole) drawRect(ground) }
            .then(if (behind) Modifier.clearAndSetSemantics { } else Modifier),
    ) { content() }
}

private class Uncovered(private val left: Float, private val right: Float, private val amount: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) =
        Outline.Rectangle(Rect(left * (1f - amount), 0f, right + (size.width - right) * amount, size.height))
}

/** It ends at [edge], or goes on to the end of the window as far as [open] says. */
private fun Modifier.fadeRight(ground: Color, edge: Dp, open: () -> Float): Modifier = drawWithContent {
    drawContent()
    val long = 200.dp.toPx()
    val end = lerp(edge.toPx(), size.width + long, open().coerceIn(0f, 1f))
    val from = end - long
    if (from < size.width) drawRect(Brush.horizontalGradient(listOf(ground.copy(alpha = 0f), ground), from, end), Offset(from, 0f), Size(size.width - from, size.height))
}

/**
 * Whether the list has the window to itself now. On the way to another place that changes half way, where neither page
 * can be seen. When something is opened from Home, or closed, the list goes for a moment and comes back in its new width.
 */
@Composable
private fun divided(workspace: Workspace, dip: Animatable<Float, AnimationVector1D>): Boolean {
    val wanted = workspace.listAloneNow
    if (workspace.passage.moving && workspace.laidAlone != wanted) workspace.laidAlone = wanted
    LaunchedEffect(wanted) {
        if (workspace.laidAlone != wanted) {
            // The last bit of the way can't be seen, and nobody has to wait for it.
            val goes = launch { dip.animateTo(0f, Springs.quick()) }
            snapshotFlow { dip.value }.first { it < 0.04f }
            goes.cancel()
            dip.snapTo(0f)
            workspace.laidAlone = wanted
        }
        dip.animateTo(1f, Springs.settle())
    }
    return workspace.laidAlone
}

/** Sets how the conversation and its companion share the room. */
@Composable
private fun Handle(workspace: Workspace, panes: PaneWidths, modifier: Modifier) {
    val color = Vita.colors.line
    val text = LocalResources.current
    fun change(by: Float) {
        workspace.sideShare = (workspace.sideShare + by).coerceIn(panes.shares)
    }
    val density = LocalDensity.current.density
    val drag = rememberDraggableState { change(-it / density / panes.rest.value) }
    Box(
        modifier.width(24.dp).fillMaxHeight().pointerHoverIcon(PointerIcon.Hand).draggable(drag, Orientation.Horizontal)
            .semantics {
                contentDescription = text.getString(R.string.app_divider)
                customActions = listOf(
                    CustomAccessibilityAction(text.getString(R.string.app_divider_more)) { change(-0.1f); true },
                    CustomAccessibilityAction(text.getString(R.string.app_divider_less)) { change(0.1f); true },
                )
            }
            .drawBehind {
                val height = 40.dp.toPx()
                val width = 4.dp.toPx()
                drawRoundRect(color, Offset((size.width - width) / 2, (size.height - height) / 2), Size(width, height), CornerRadius(width))
            },
    )
}

/** Beside a list from which nothing was chosen. */
@Composable
private fun Nothing(workspace: Workspace) = Box(Modifier.fillMaxSize().background(Vita.colors.ground), contentAlignment = Alignment.Center) {
    // A page that is on its way out still has its own words.
    if (workspace.main.layers.isNotEmpty()) return@Box
    val place = Place.entries[workspace.passage.front]
    Text(
        stringResource(
            when (place) {
                Place.PullRequests -> R.string.app_choose_pull_request
                Place.Issues -> R.string.app_choose_issue
                else -> R.string.app_choose_thread
            },
        ),
        Vita.type.body, Modifier.goesWith(workspace.passage, place.ordinal), color = Vita.colors.faint,
    )
}
