package dev.mako.vita.code.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.ThreadRowLayout
import dev.mako.vita.code.ui.CardPlace
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Skeleton
import dev.mako.vita.code.ui.menu.LocalOrigin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.touchRow
import kotlinx.coroutines.delay

/** The parts every row of the list and of a search needs. */
@Stable
internal class HomeParts(val store: HomeStore, val ui: HomeUi, val actions: HomeActions, val menus: MenuMaker, val navigator: Navigator, val layout: ThreadRowLayout)

/** Rows in the shape of what is coming. Fast loads never show them. */
@Composable
internal fun LoadingRows() {
    val words = stringResource(R.string.home_loading_threads)
    var due by remember { mutableStateOf(false) }
    val bare = bare()
    LaunchedEffect(Unit) { delay(150); due = true }
    AnimatedVisibility(due, enter = fadeIn(Springs.settle())) {
        val card = CardPlace(first = true, last = true)
        Column(Modifier.fillMaxWidth().padding(top = 14.dp).onCard(card, !bare).cardEnds(card).clearAndSetSemantics { contentDescription = words }) {
            listOf(0.72f, 0.5f, 0.64f, 0.4f, 0.58f).forEach { width ->
                Row(Modifier.padding(horizontal = CardText, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!bare) Skeleton(Modifier.size(MarkSize), CircleShape)
                    Column(Modifier.padding(start = if (bare) 0.dp else TextInset - MarkSize), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Skeleton(Modifier.fillMaxWidth(width).height(14.dp))
                        Skeleton(Modifier.fillMaxWidth(width * 0.6f).height(11.dp))
                    }
                }
            }
        }
    }
}

/** A thread with everything it can do: tap, hold, swipe, choose. */
@Composable
internal fun ThreadItem(row: ThreadRow, parts: HomeParts, modifier: Modifier = Modifier, at: CardPlace? = null, onOpened: () -> Unit = {}) {
    val ui = parts.ui
    val actions = parts.actions
    val view = LocalView.current
    val radius = with(LocalDensity.current) { CardRound.toPx() }
    val place = remember { Place() }
    val origin = rememberOrigin(corner = CardRound)
    val aside = @Composable { Aside(row) }
    val selecting = ui.selected != null
    val chosen = ui.selected?.contains(row.key) == true
    fun open() {
        if (ui.openSwipe != null) {
            ui.openSwipe = null
            return
        }
        onOpened()
        actions.open(row, place.at?.takeIf { it.isAttached }?.boundsInRoot(), radius)
    }
    fun act(action: RowAction) = if (action == RowAction.Snooze) parts.menus.snooze(row, origin, aside) else actions.run(action, row.key)
    val taps = remember(row, actions) {
        RowTaps(
            onPull = { actions.openPull(row) }, onIssue = { actions.openIssue(row) }, onWoke = { actions.clearWoke(row.key) },
            onPressure = { parts.navigator.explain(say(R.string.home_busy_computer), row.pressure.orEmpty()) },
        )
    }
    // Asked for only while it is on screen.
    val pull = row.pull?.link
    LaunchedEffect(row.environmentId, pull) { if (pull != null && pull.snapshot == null) parts.store.pullStates.want(row.environmentId, pull) }
    val tap = stringResource(if (selecting) R.string.home_choose else R.string.home_open)
    SwipeRow(row.key, row.swipe, ui, enabled = !selecting, onAction = { act(it) }, modifier = modifier) {
        Box(
            Modifier.placed(place).fillMaxWidth()
                .touchRow(label = tap, onLongPress = if (selecting) null else ({ parts.menus.open(row, origin, aside) })) {
                    if (selecting) {
                        if (!row.launching) {
                            Haptics.tick(view)
                            ui.toggle(row.key)
                        }
                    } else {
                        open()
                    }
                }
                .clearAndSetSemantics {
                    contentDescription = row.spoken(parts.store.facts.progress[row.key, row.runId]?.plan)
                    if (selecting) selected = chosen
                    role = Role.Button
                    onClick(tap) { if (selecting) ui.toggle(row.key) else open(); true }
                    if (!selecting) customActions = buildList {
                        row.swipe?.spoken?.forEach { add(CustomAccessibilityAction(say(it.label)) { act(it); true }) }
                        if (!row.launching) add(CustomAccessibilityAction(say(R.string.home_more_actions)) { parts.menus.open(row, origin, aside); true })
                        if (row.pull != null) add(CustomAccessibilityAction(say(R.string.home_open_pull)) { taps.onPull(); true })
                        if (row.issues.isNotEmpty()) add(CustomAccessibilityAction(say(R.string.home_open_issue)) { taps.onIssue(); true })
                        if (row.status?.woke == true) add(CustomAccessibilityAction(say(R.string.home_clear_woke)) { taps.onWoke(); true })
                        if (row.pressure != null) add(CustomAccessibilityAction(say(R.string.home_why_warning)) { taps.onPressure(); true })
                    }
                }.menuOrigin(origin),
        ) { CompositionLocalProvider(LocalOrigin provides origin) { RowView(row, parts, Modifier.cardEnds(at), selecting = selecting, selected = chosen, taps = taps.takeIf { !selecting }) } }
    }
}

@Composable
internal fun UnsentItem(row: UnsentRow, parts: HomeParts, modifier: Modifier = Modifier, at: CardPlace? = null) {
    val place = remember { Place() }
    val origin = rememberOrigin(corner = CardRound)
    val radius = with(LocalDensity.current) { CardRound.toPx() }
    val swipe = if (row.checkIssue) null else RowSwipe(if (row.draft) RowAction.Discard else RowAction.Delete, null)
    SwipeRow("unsent:${row.id}", swipe, parts.ui, enabled = swipe != null && parts.ui.selected == null, onAction = { parts.actions.discardUnsent(row) }, modifier = modifier) {
        Box(
            Modifier.placed(place).touchRow(
                label = stringResource(if (row.checkIssue) R.string.home_unsent_check else R.string.home_edit),
                onLongPress = {
                    parts.ui.openSwipe = null
                    if (row.draft) parts.actions.previewDraft(row) else parts.menus.open(row, origin)
                },
            ) { if (parts.ui.openSwipe != null) parts.ui.openSwipe = null else parts.actions.openUnsent(row, place.at?.takeIf { it.isAttached }?.boundsInRoot(), radius) }.menuOrigin(origin),
        ) { CompositionLocalProvider(LocalOrigin provides origin) { UnsentView(row, Modifier.cardEnds(at)) } }
    }
}
