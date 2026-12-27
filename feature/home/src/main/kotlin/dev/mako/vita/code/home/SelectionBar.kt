package dev.mako.vita.code.home

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.dock.DockOutline
import dev.mako.vita.code.ui.kit.Figures
import dev.mako.vita.code.ui.kit.floating
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.thread.SnoozePanel
import dev.mako.vita.code.ui.thread.groupPage
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.BulkActions
import dev.mako.vita.protocol.HomeThread
import dev.mako.vita.protocol.SnoozeSetting

/** What can be done with the chosen threads. An action that reaches only some of them says how many. */
@Composable
internal fun SelectionBar(parts: HomeParts, visible: List<String>) {
    val ui = parts.ui
    val actions = parts.actions
    val selected = ui.selected.orEmpty()
    // Read again whenever the list changes, since what is possible changes with it.
    val state by parts.store.state.collectAsStateWithLifecycle()
    val plan = remember(selected, visible, state) {
        val snapshot = parts.store.snapshot
        BulkActions(
            selected.mapNotNull { snapshot.threads[it] }, System.currentTimeMillis(), snapshot.queued,
            mayOperate = { snapshot.machines[it]?.mayOperate == true }, mayTriage = { snapshot.machines[it]?.mayTriage == true },
        )
    }
    fun label(name: String, threads: List<HomeThread>) = if (threads.size in 1 until selected.size) say(R.string.home_action_partly, name, threads.size) else name
    fun keys(threads: List<HomeThread>) = threads.map { it.key }
    fun finish(run: () -> Unit) {
        ui.selected = null
        run()
    }
    val all = selected.isNotEmpty() && selected.containsAll(visible)
    val menus = LocalMenus.current
    val origin = rememberOrigin(corner = 30.dp, side = 0.dp)
    val ground = Vita.colors.ground
    val snoozes = plan.snooze.firstOrNull()?.let { actions.machine(it.environmentId) }?.snoozes ?: SnoozeSetting.Default
    fun snooze(until: Long) = finish { actions.snooze(keys(plan.snooze), until) }
    fun head() = MenuHead(sayCount(R.plurals.home_selected, selected.size))
    // It stands where the bar of the app was, which steps aside for it.
    Column(
        Modifier.onSizeChanged { ui.barHeight = it.height }.drawWithCache {
            // The list runs out before it, as it does before the bar of the app.
            val fade = Brush.verticalGradient(listOf(ground.copy(alpha = 0f), ground), startY = -16.dp.toPx(), endY = 26.dp.toPx())
            onDrawBehind { drawRect(fade, Offset(0f, -16.dp.toPx()), Size(size.width, size.height + 16.dp.toPx())) }
        }.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)).padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
            .menuOrigin(origin).widthIn(max = 640.dp).fillMaxWidth()
            .floating(DockOutline)
            .pointerInput(Unit) { detectTapGestures { } }.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.Close, stringResource(R.string.home_stop_selecting)) { ui.selected = null }
            Box(Modifier.weight(1f).padding(start = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                if (selected.isEmpty()) Text(stringResource(R.string.home_choose_threads), Vita.type.row, maxLines = 2)
                else Figures(pluralStringResource(R.plurals.home_selected, selected.size, selected.size), Vita.type.row.copy(fontFeatureSettings = "tnum"), align = Alignment.Start)
            }
            if (visible.isNotEmpty() || all) Text(
                stringResource(if (all) R.string.home_deselect_all else if (ui.searching) R.string.home_select_all else R.string.home_select_visible), Vita.type.label.copy(textAlign = TextAlign.Center),
                Modifier.touchRow(inset = 0.dp) { ui.selected = if (all) emptySet() else selected + visible }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 14.dp),
            )
        }
        val settles = plan.settle.isNotEmpty() || plan.unsettle.isEmpty()
        val first = if (settles) label(stringResource(R.string.home_settle), plan.settle) else label(stringResource(R.string.home_reopen), plan.unsettle)
        val second = if (plan.wakes) stringResource(R.string.home_wake) else label(stringResource(R.string.home_snooze), plan.snooze)
        BoxWithConstraints {
            val room = maxWidth
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(first, Modifier.weight(1f), enabled = plan.primary.isNotEmpty()) {
                    finish { if (settles) actions.settle(keys(plan.settle)) else actions.unsettle(keys(plan.unsettle)) }
                }
                Button(second, Modifier.weight(1f), tone = Tone.Quiet, enabled = plan.wakes || plan.snooze.isNotEmpty()) {
                    if (plan.wakes) finish { actions.wake(keys(plan.wake)) } else menus.open(Menu(head(), content = { close -> SnoozePanel(snoozes) { close(); snooze(it) } }), origin)
                }
                // An operable thread always has Pin or Unpin. With triage alone only the other
                // settlement or snooze action can be left for the menu.
                val more = plan.pin.isNotEmpty() || plan.unpin.isNotEmpty() || settles && plan.unsettle.isNotEmpty() ||
                    if (plan.wakes) plan.snooze.isNotEmpty() else plan.wake.isNotEmpty()
                MoreActions(named(first, second, room), more) {
                    // Whoever says yes knows first which of the chosen ones are not meant.
                    val stays = (selected.size - plan.delete.size).takeIf { it > 0 }?.let { sayCount(R.plurals.home_delete_stay, it) }
                    fun item(name: String, icon: String, threads: List<HomeThread>, note: String? = null, run: (List<String>) -> Unit) = if (threads.isEmpty()) null else Act(label(name, threads), icon = icon, note = note) { finish { run(keys(threads)) } }
                    menus.open(
                        Menu(
                            head(),
                            groups = listOf(
                                listOfNotNull(
                                    item(say(R.string.home_reopen), Icons.Reopen, plan.unsettle.takeIf { settles }.orEmpty()) { actions.unsettle(it) },
                                    item(say(R.string.home_wake), Icons.Wake, plan.wake.takeIf { !plan.wakes }.orEmpty()) { actions.wake(it) },
                                    snoozeEntry(snoozes, label(say(R.string.home_snooze), plan.snooze)) { snooze(it) }.takeIf { plan.wakes && plan.snooze.isNotEmpty() },
                                    item(say(R.string.home_pin), Icons.Pin, plan.pin) { actions.pin(it) },
                                    item(say(R.string.home_unpin), Icons.Unpin, plan.unpin) { actions.unpin(it) },
                                    item(say(dev.mako.vita.code.core.R.string.core_menu_read), Icons.Eye, plan.read) { actions.markRead(it) },
                                    item(say(R.string.home_mark_unread), Icons.Unread, plan.unread) { actions.markUnread(it) },
                                    item(sayCount(R.plurals.home_new_titles, plan.retitle.size), Icons.NewTitle, plan.retitle, sayCount(R.plurals.home_new_titles_about, plan.retitle.size)) { actions.retitle(it) },
                                    groupPage(parts.store.graph, parts.navigator, null, leaves = selected.any { actions.thread(it)?.shell?.group != null }) { group -> finish { actions.setGroup(selected, group) } }
                                        .takeIf { selected.isNotEmpty() && selected.all { key -> actions.thread(key)?.let { actions.machine(it.environmentId) }?.groups == true } },
                                    item(say(R.string.home_archive), Icons.Archive, plan.archive, (selected.size - plan.archive.size).takeIf { it > 0 }?.let { sayCount(R.plurals.home_archive_stay, it) } ?: say(dev.mako.vita.code.core.R.string.core_menu_archive_about)) { actions.archive(it) },
                                ),
                                listOfNotNull(
                                    // The question can be called off, so the selection stays until the threads are gone.
                                    Ask(label(say(R.string.home_delete), plan.delete), listOfNotNull(sayCount(R.plurals.home_delete_good, plan.delete.size), stays).joinToString(" "), say(R.string.home_delete), icon = Icons.Trash, note = stays) { actions.remove(keys(plan.delete)) }.takeIf { plan.delete.isNotEmpty() },
                                ),
                            ),
                        ),
                        origin,
                    )
                }
            }
        }
    }
}

/** Whether the third button can say its name with both others still in one line. */
@Composable
private fun named(first: String, second: String, room: Dp): Boolean {
    val measurer = rememberTextMeasurer()
    val style = Vita.type.label
    val more = stringResource(CoreR.string.core_menu_more)
    val density = LocalDensity.current
    return remember(first, second, more, room, style, density) {
        fun wide(words: String) = with(density) { measurer.measure(words, style, softWrap = false, maxLines = 1).size.width.toDp() } + ButtonSides * 2
        maxOf(wide(first), wide(second)) <= (room - wide(more) - 16.dp) / 2
    }
}

/** What a button has on both sides of its words. */
private val ButtonSides = 20.dp

@Composable
private fun MoreActions(named: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.home_more_actions)
    if (!named) return IconButton(Icons.More, label, fill = Vita.colors.lifted, enabled = enabled, onClick = onClick)
    Box(
        Modifier.semantics { contentDescription = label }.press(enabled, onClick = onClick).background(Vita.colors.lifted, Shapes.button).heightIn(min = 48.dp).padding(horizontal = ButtonSides, vertical = 15.dp),
        contentAlignment = Alignment.Center,
    ) { Text(stringResource(CoreR.string.core_menu_more), Vita.type.label, Modifier.clearAndSetSemantics { }, color = if (enabled) Vita.colors.ink else Vita.colors.faint, maxLines = 1) }
}
