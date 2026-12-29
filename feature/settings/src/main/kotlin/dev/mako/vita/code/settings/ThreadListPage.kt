package dev.mako.vita.code.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import android.content.res.Resources
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.RowItem
import dev.mako.vita.code.data.RowLine
import dev.mako.vita.code.data.RowToken
import dev.mako.vita.code.data.SwipeAction
import dev.mako.vita.code.data.SwipeActions
import dev.mako.vita.code.data.ThreadRowLayout
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.CardRows
import dev.mako.vita.code.ui.Haptics
import androidx.compose.ui.platform.LocalDensity
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import java.time.Instant

private val RowItem.title: Int
    get() = when (this) {
        RowItem.Title -> R.string.settings_item_title
        RowItem.ProjectIcon -> R.string.settings_item_icon
        RowItem.ProjectName -> R.string.settings_item_project
        RowItem.Environment -> R.string.settings_item_machine
        RowItem.Branch -> R.string.settings_item_branch
        RowItem.Terminals -> R.string.settings_item_terminals
        RowItem.PullRequest -> R.string.settings_item_pull
        RowItem.Issues -> R.string.settings_item_issues
        RowItem.Provider -> R.string.settings_item_provider
        RowItem.Subagents -> R.string.settings_item_subagents
        RowItem.Time -> R.string.settings_item_time
        RowItem.Spacer -> R.string.settings_item_spacer
    }

private val RowLine.title: Int
    get() = when (this) {
        RowLine.Top -> R.string.settings_line_top
        RowLine.Middle -> R.string.settings_line_middle
        RowLine.Bottom -> R.string.settings_line_bottom
        RowLine.Hidden -> R.string.settings_line_hidden
    }

/** The own layout while the list shows the standard one, so that going back and forth loses nothing. */
private val OwnLayout = pref("threadRowLayoutOwn", emptyMap<String, List<String>>())

@Composable
fun ThreadListPage(onBack: (() -> Unit)?) {
    val prefs = LocalGraph.current.prefs
    val resources = LocalResources.current
    val navigator = LocalNavigator.current
    val corner = with(LocalDensity.current) { 16.dp.toPx() }
    val stored by prefs.state(DevicePrefs.threadRowLayout)
    val layout = remember(stored) { ThreadRowLayout.resolve(stored) }
    ServerPage(stringResource(R.string.settings_page_threads), onBack) { state, scope ->
        item(key = "sample") { Samples(layout, own = stored.isNotEmpty()) }
        section("order") {
            Setting(Spot.Order)
            val experiment = stringResource(R.string.settings_experiment)
            Setting(Spot.ByProject, "$experiment. ${stringResource(R.string.settings_labs_by_project_detail)}")
            Setting(Spot.GroupTint, experiment)
        }
        section("swipes", resources.getString(R.string.settings_swipes)) { SwipeChoices() }
        section("tile") {
            Unfolding(stringResource(R.string.settings_tile), Spot.Tile.value(state), null, Modifier.spot(Spot.Tile), Spot.Tile.isAim()) { TileChoices() }
            Setting(Spot.TilePictures)
        }
        section("archive") { OpenRow(stringResource(R.string.settings_page_archive)) { navigator.open(Route.Archive(null), it, corner) } }
        onComputers(state, scope, SettleKeys) {
            section("settle", resources.getString(R.string.settings_settle_auto)) {
                Text(stringResource(R.string.settings_settle_auto_detail), Vita.type.small, Modifier.padding(horizontal = RowEdge, vertical = 10.dp), color = Vita.colors.muted)
                AutoSettle(state, scope)
            }
        }
        advanced {
            Section(stringResource(R.string.settings_row_lines), if (stored.isEmpty()) null else stringResource(R.string.settings_row_lines_note)) {
                ThreadLayoutChoices(stored, layout)
            }
            Section { Setting(Spot.Grouping) }
        }
    }
}

@Composable
internal fun ThreadLayoutChoices(stored: Map<String, List<String>>, layout: ThreadRowLayout) {
    val prefs = LocalGraph.current.prefs
    fun save(next: Map<String, List<String>>) {
        prefs[DevicePrefs.threadRowLayout] = next
        // Never earlier than what an agent set, or a server with a fast clock would undo this edit.
        prefs[DevicePrefs.threadRowLayoutSetAt] = maxOf(prefs[DevicePrefs.threadRowLayoutSetAt], Instant.now().toString())
    }
    RowLayout(stored, layout, onSave = { save(it) }) { own ->
        if (!own) prefs[OwnLayout] = stored
        save(if (own) prefs[OwnLayout].ifEmpty { ThreadRowLayout.Default.stored() } else emptyMap())
    }
}

/** What stands in a row: as the app does it, or put together by the user. Only the second has something to arrange. */
@Composable
private fun RowLayout(stored: Map<String, List<String>>, layout: ThreadRowLayout, onSave: (Map<String, List<String>>) -> Unit, onOwn: (Boolean) -> Unit) {
    val own = stored.isNotEmpty()
    Segments(listOf(stringResource(R.string.settings_rows_standard), stringResource(R.string.settings_rows_own)), if (own) 1 else 0, Modifier.padding(horizontal = 8.dp).padding(top = 2.dp, bottom = 2.dp).spot(Spot.RowLines)) { if ((it == 1) != own) onOwn(it == 1) }
    if (!own) return
    Lines(layout, { onSave(it.stored()) })
    SwitchRow(stringResource(R.string.settings_same_height), layout.sameHeight, stringResource(R.string.settings_same_height_detail), modifier = Modifier.spot(Spot.SameHeight)) { onSave(layout.copy(sameHeight = it).stored()) }
    Reveal(stored != ThreadRowLayout.Default.stored()) { ValueRow(stringResource(R.string.settings_rows_reset)) { onSave(ThreadRowLayout.Default.stored()) } }
}

internal val SwipeAction.title: Int
    get() = when (this) {
        SwipeAction.Settle -> R.string.settings_swipe_settle
        SwipeAction.Pin -> R.string.settings_swipe_pin
        SwipeAction.CopyThread -> R.string.settings_swipe_copy
        SwipeAction.MarkRead -> dev.mako.vita.code.core.R.string.core_menu_read
        SwipeAction.MarkUnread -> R.string.settings_swipe_unread
        SwipeAction.Snooze -> R.string.settings_swipe_snooze
    }

/** The facts as chips on their lines. Hold one to carry it to another place, or tap it for its options. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Lines(saved: ThreadRowLayout, onSave: (ThreadRowLayout) -> Unit) {
    val view = LocalView.current
    val menus = LocalMenus.current
    val resources = LocalResources.current
    var layout by remember(saved) { mutableStateOf(saved) }
    var held by remember { mutableStateOf<String?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    var root by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val chips = remember { HashMap<String, Rect>() }
    val lanes = remember { HashMap<RowLine, Rect>() }
    val save by rememberUpdatedState(onSave)

    fun place(key: String) {
        val line = lanes.entries.firstOrNull { finger.y in it.value.top..it.value.bottom }?.key ?: return
        val others = layout[line].filter { it.key != key && it.item != RowItem.Terminals }
        // Before the first chip whose middle lies after the finger, in reading order.
        val before = others.indexOfFirst { chip -> chips[chip.key]?.let { finger.y < it.top || (finger.y <= it.bottom && finger.x < it.center.x) } == true }
        val next = layout.move(key, line, if (before < 0) Int.MAX_VALUE else before)
        // A spacer let go over the hidden line disappears, so that waits until it is let go.
        if (next.find(key) == null || next == layout) return
        layout = next
        Haptics.tick(view)
    }

    val carried = Modifier.carried(
        Unit,
        onLift = { at ->
            finger = at
            held = chips.entries.firstOrNull { (key, place) -> layout.find(key) != null && at in place }?.key
            held != null
        },
        onDrop = {
            held?.let { key ->
                val over = lanes.entries.firstOrNull { finger.y in it.value.top..it.value.bottom }?.key
                val spacer = layout.find(key)?.let { (line, at) -> layout[line][at].item == RowItem.Spacer } == true
                if (over == RowLine.Hidden && spacer) layout = layout.move(key, RowLine.Hidden, 0)
            }
            held = null
            save(layout)
        },
    ) { by ->
        finger += by
        held?.let(::place)
    }
    Box(Modifier.onGloballyPositioned { root = it }.then(carried)) {
        CardRows {
            RowLine.entries.forEach { line ->
                Column(
                    Modifier.cardRow(RowEdge).fillMaxWidth().onGloballyPositioned { spot -> root?.takeIf { it.isAttached }?.let { lanes[line] = it.localBoundingBoxOf(spot) } }
                        .padding(horizontal = RowEdge, vertical = 8.dp),
                ) {
                    Text(stringResource(line.title), Vita.type.small, Modifier.padding(bottom = 4.dp), color = Vita.colors.muted)
                    FlowRow(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(if (largeText()) 6.dp else 0.dp)) {
                        layout[line].filter { it.item != RowItem.Terminals }.forEach { token ->
                            key(token.key) {
                                val origin = rememberOrigin(20.dp, 0.dp)
                                RowChip(
                                    token,
                                    Modifier.menuOrigin(origin).graphicsLayer { alpha = if (held == token.key) 0.25f else 1f }
                                        .onGloballyPositioned { spot -> root?.takeIf { it.isAttached }?.let { chips[token.key] = it.localBoundingBoxOf(spot) } }
                                        .chipActions(token, line, layout) { save(it) },
                                ) { menus.open(chipMenu(token, line, resources) { change -> save(change(layout)) }, origin) }
                            }
                        }
                    }
                }
            }
            if (layout.spacers < ThreadRowLayout.MaxSpacers) {
                ValueRow(stringResource(R.string.settings_add_spacer), modifier = Modifier.spot(Spot.RowSpace)) { onSave(layout.addSpacer(RowLine.Bottom)) }
                Explain(stringResource(R.string.settings_add_spacer_detail))
            }
        }
        val token = held?.let { key -> layout.find(key)?.let { (line, at) -> layout[line][at] } }
        if (token != null) {
            RowChip(
                token,
                Modifier.graphicsLayer {
                    translationX = finger.x - size.width / 2
                    translationY = finger.y - size.height * 0.75f
                    scaleX = 1.06f
                    scaleY = 1.06f
                },
            ) {}
        }
    }
}

/** What dragging does, for people who don't drag. */
@Composable
private fun Modifier.chipActions(token: RowToken, line: RowLine, layout: ThreadRowLayout, onSave: (ThreadRowLayout) -> Unit): Modifier {
    val at = layout[line].indexOfFirst { it.key == token.key }
    val earlier = stringResource(R.string.settings_move_earlier)
    val later = stringResource(R.string.settings_move_later)
    val lines = RowLine.entries.filter { it != line && (token.item != RowItem.Title || it != RowLine.Hidden) }.map { it to stringResource(R.string.settings_move_to, stringResource(it.title)) }
    return semantics {
        customActions = listOfNotNull(
            CustomAccessibilityAction(earlier) { onSave(layout.move(token.key, line, at - 1)); true }.takeIf { at > 0 },
            CustomAccessibilityAction(later) { onSave(layout.move(token.key, line, at + 1)); true }.takeIf { at < layout[line].lastIndex },
        ) + lines.map { (target, label) -> CustomAccessibilityAction(label) { onSave(layout.move(token.key, target, Int.MAX_VALUE)); true } }
    }
}

@Composable
private fun RowChip(token: RowToken, modifier: Modifier, onTap: () -> Unit) = Box(modifier.heightIn(min = 48.dp).press(onClick = onTap), contentAlignment = Alignment.Center) {
    Text(stringResource(token.item.title), Vita.type.label, Modifier.background(Vita.colors.lifted, CircleShape).padding(horizontal = 14.dp, vertical = 9.dp), maxLines = 1)
}

/** How one fact looks, and where else it can go. */
private fun chipMenu(token: RowToken, line: RowLine, text: Resources, onChange: ((ThreadRowLayout) -> ThreadRowLayout) -> Unit): Menu {
    val forms = token.item.forms.map { form ->
        val name = when (form) {
            "wide" -> R.string.settings_form_wide
            "compact" -> R.string.settings_form_compact
            "truncate" -> R.string.settings_form_one_line
            else -> R.string.settings_form_wrap
        }
        Act(text.getString(name), chosen = form == token.form && line != RowLine.Hidden) {
            // Choosing how something looks also means wanting to see it.
            onChange { layout -> layout.withForm(token.key, form).let { if (line == RowLine.Hidden) it.move(token.key, RowLine.Bottom, Int.MAX_VALUE) else it } }
        }
    }
    val places = RowLine.entries.filter { it != line && (token.item != RowItem.Title || it != RowLine.Hidden) }.map { target ->
        val name = if (target != RowLine.Hidden) text.getString(R.string.settings_move_to, text.getString(target.title)) else text.getString(if (token.item == RowItem.Spacer) R.string.settings_remove_item else R.string.settings_hide_item)
        Act(name) { onChange { it.move(token.key, target, Int.MAX_VALUE) } }
    }
    return Menu(MenuHead(text.getString(token.item.title), text.getString(line.title)), groups = listOf(forms, places))
}

@Composable
internal fun SwipeChoices() {
    val prefs = LocalGraph.current.prefs
    val swipes by prefs.state(DevicePrefs.swipeActions)
    val names = SwipeAction.entries.map { Choice(it, stringResource(it.title)) }
    PickRow(stringResource(R.string.settings_swipe_full), names, swipes.full, modifier = Modifier.spot(Spot.SwipeFull)) { prefs[DevicePrefs.swipeActions] = swipes.withFull(it) }
    PickRow(stringResource(R.string.settings_swipe_second), names.filter { it.value != swipes.full }, swipes.secondary, modifier = Modifier.spot(Spot.SwipeSecond), open = false) { prefs[DevicePrefs.swipeActions] = swipes.withSecondary(it) }
    Reveal(swipes != SwipeActions()) { ValueRow(stringResource(R.string.settings_swipes_reset)) { prefs[DevicePrefs.swipeActions] = SwipeActions() } }
}
